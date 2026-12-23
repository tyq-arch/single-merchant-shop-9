package com.shop.services;

import com.shop.db.Jdbc;
import com.shop.enums.Enums;
import com.shop.errors.NotFoundException;
import com.shop.util.Utils;
import com.shop.web.Validation;
import org.springframework.stereotype.Service;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 商家知识库：后台增删改查 + 智能体检索。
 *
 * <p>检索采用本地轻量向量空间模型（字符 bigram / 英文词项 TF-IDF 余弦相似度）
 * 叠加关键词精确命中与标题命中加权，不依赖外部 embedding 服务；知识条目数量
 * 在数百条以内时按请求实时计算即可，无需额外向量库。
 */
@Service
public class KnowledgeService {

    private static final int MAX_CATEGORY = 32;
    private static final int MAX_TITLE = 100;
    private static final int MAX_CONTENT = 5000;
    private static final int MAX_KEYWORDS = 500;
    private static final int MAX_SORT_ORDER = 9999;

    private static final Pattern KEYWORD_SPLIT = Pattern.compile("[,，、;；\\s]+");

    private final LogService logs;

    public KnowledgeService(LogService logs) {
        this.logs = logs;
    }

    // --------------------------- 后台 CRUD ---------------------------

    public Map<String, Object> list(Connection conn, String keyword, int page, int pageSize) throws Exception {
        String q = keyword == null ? "" : keyword.trim();
        StringBuilder where = new StringBuilder();
        List<Object> args = new ArrayList<>();
        if (!q.isEmpty()) {
            where.append(" WHERE (id LIKE ? OR category LIKE ? OR title LIKE ? OR content LIKE ? OR keywords LIKE ?)");
            String like = "%" + q + "%";
            for (int i = 0; i < 5; i++) {
                args.add(like);
            }
        }
        Long total = Jdbc.scalarLong(conn,
                "SELECT COUNT(*) AS c FROM merchant_knowledge" + where,
                args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(pageSize);
        pageArgs.add((long) (page - 1) * pageSize);
        List<Map<String, Object>> rows = Jdbc.query(conn,
                "SELECT * FROM merchant_knowledge" + where
                        + " ORDER BY sort_order ASC, updated_at DESC, rowid DESC LIMIT ? OFFSET ?",
                pageArgs.toArray());
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            items.add(item(row));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items);
        result.put("total", total == null ? 0L : total);
        result.put("page", page);
        result.put("page_size", pageSize);
        return result;
    }

    public Map<String, Object> create(Connection conn, String sellerId, Map<String, Object> body) throws Exception {
        KnowledgeInput input = validate(body);
        String id = "kb-" + Utils.newId();
        String now = Utils.nowIso();
        Jdbc.update(conn,
                "INSERT INTO merchant_knowledge "
                        + "(id, category, title, content, keywords, sort_order, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                id, input.category, input.title, input.content, input.keywords, input.sortOrder, now, now);
        logs.logAction(conn, sellerId, Enums.LogAction.CREATE_KNOWLEDGE, "新增知识条目：" + input.title);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("message", "知识条目创建成功");
        result.put("item", require(conn, id));
        return result;
    }

    public Map<String, Object> update(Connection conn, String sellerId, String id, Map<String, Object> body)
            throws Exception {
        Map<String, Object> existing = require(conn, id);
        KnowledgeInput input = validate(body);
        Jdbc.update(conn,
                "UPDATE merchant_knowledge SET category = ?, title = ?, content = ?, keywords = ?, "
                        + "sort_order = ?, updated_at = ? WHERE id = ?",
                input.category, input.title, input.content, input.keywords, input.sortOrder,
                Utils.nowIso(), id);
        logs.logAction(conn, sellerId, Enums.LogAction.UPDATE_KNOWLEDGE,
                "更新知识条目：" + Jdbc.strOf(existing, "title") + " -> " + input.title);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("message", "知识条目已更新");
        result.put("item", require(conn, id));
        return result;
    }

    public Map<String, Object> delete(Connection conn, String sellerId, String id) throws Exception {
        Map<String, Object> existing = require(conn, id);
        Jdbc.update(conn, "DELETE FROM merchant_knowledge WHERE id = ?", id);
        logs.logAction(conn, sellerId, Enums.LogAction.DELETE_KNOWLEDGE,
                "删除知识条目：" + Jdbc.strOf(existing, "title"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("message", "知识条目已删除");
        return result;
    }

    private Map<String, Object> require(Connection conn, String id) throws Exception {
        Map<String, Object> row = Jdbc.queryOne(conn,
                "SELECT * FROM merchant_knowledge WHERE id = ?", id);
        if (row == null) {
            throw new NotFoundException("知识条目不存在");
        }
        return item(row);
    }

    // --------------------------- 智能体检索（RAG Retrieval） ---------------------------

    /**
     * 按问题检索最相关的知识条目。
     *
     * <p>先把文档转成 TF-IDF 向量（标题权重 3、关键词权重 4、正文权重 1），
     * 用余弦相似度衡量语义相近程度；再叠加词库里关键词的精确命中（+10）
     * 和标题精确命中（+5），兼顾词面匹配与模糊扩展。返回分数最高的 limit 条。
     */
    public List<Map<String, Object>> retrieve(Connection conn, String question, int limit) throws Exception {
        List<Map<String, Object>> rows = Jdbc.query(conn,
                "SELECT * FROM merchant_knowledge ORDER BY sort_order ASC, id ASC");
        if (rows.isEmpty()) {
            return Collections.emptyList();
        }
        String query = question == null ? "" : question.trim();
        int capped = Math.max(1, Math.min(limit, rows.size()));
        if (query.isEmpty()) {
            return top(rows, capped);
        }

        String queryLower = query.toLowerCase(Locale.ROOT);
        Map<String, Double> queryTf = new HashMap<>();
        addTokens(queryTf, tokenize(queryLower), 1.0);

        List<Map<String, Double>> docTfs = new ArrayList<>();
        Map<String, Integer> df = new HashMap<>();
        for (Map<String, Object> row : rows) {
            Map<String, Double> tf = new HashMap<>();
            addTokens(tf, tokenize(str(row, "title").toLowerCase(Locale.ROOT)), 3.0);
            addTokens(tf, tokenize(str(row, "keywords").toLowerCase(Locale.ROOT)), 4.0);
            addTokens(tf, tokenize(str(row, "content").toLowerCase(Locale.ROOT)), 1.0);
            docTfs.add(tf);
            for (String token : tf.keySet()) {
                df.put(token, df.getOrDefault(token, 0) + 1);
            }
        }

        int n = rows.size();
        double queryNorm = 0.0;
        Map<String, Double> queryVec = new HashMap<>();
        for (Map.Entry<String, Double> entry : queryTf.entrySet()) {
            double idf = idf(n, df.getOrDefault(entry.getKey(), 0));
            double weight = entry.getValue() * idf;
            queryVec.put(entry.getKey(), weight);
            queryNorm += weight * weight;
        }
        queryNorm = Math.sqrt(queryNorm);

        final List<Scored> scored = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> row = rows.get(i);
            Map<String, Double> tf = docTfs.get(i);
            double dot = 0.0;
            double docNorm = 0.0;
            for (Map.Entry<String, Double> entry : tf.entrySet()) {
                double weight = entry.getValue() * idf(n, df.getOrDefault(entry.getKey(), 0));
                docNorm += weight * weight;
                Double qWeight = queryVec.get(entry.getKey());
                if (qWeight != null) {
                    dot += weight * qWeight;
                }
            }
            double cosine = (queryNorm == 0.0 || docNorm == 0.0) ? 0.0 : dot / (queryNorm * Math.sqrt(docNorm));

            double boost = 0.0;
            for (String kw : splitKeywords(str(row, "keywords"))) {
                if (!kw.isEmpty() && queryLower.contains(kw)) {
                    boost += 10.0;
                }
            }
            String title = str(row, "title").toLowerCase(Locale.ROOT);
            if (!title.isEmpty() && queryLower.contains(title)) {
                boost += 5.0;
            }
            scored.add(new Scored(row, cosine * 100.0 + boost));
        }
        Collections.sort(scored, new Comparator<Scored>() {
            @Override
            public int compare(Scored left, Scored right) {
                int byScore = Double.compare(right.score, left.score);
                if (byScore != 0) {
                    return byScore;
                }
                int byOrder = Integer.compare(sortOrder(left.row), sortOrder(right.row));
                if (byOrder != 0) {
                    return byOrder;
                }
                return str(left.row, "id").compareTo(str(right.row, "id"));
            }
        });

        List<Map<String, Object>> result = new ArrayList<>();
        for (int i = 0; i < capped; i++) {
            Scored s = scored.get(i);
            Map<String, Object> item = item(s.row);
            item.put("score", Math.round(s.score * 10000.0) / 10000.0);
            result.add(item);
        }
        return result;
    }

    private static class Scored {
        final Map<String, Object> row;
        final double score;

        Scored(Map<String, Object> row, double score) {
            this.row = row;
            this.score = score;
        }
    }

    private List<Map<String, Object>> top(List<Map<String, Object>> rows, int limit) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (int i = 0; i < Math.min(limit, rows.size()); i++) {
            result.add(item(rows.get(i)));
        }
        return result;
    }

    private static double idf(int totalDocs, int docFreq) {
        return Math.log((totalDocs + 1.0) / (docFreq + 1.0)) + 1.0;
    }

    private static void addTokens(Map<String, Double> tf, List<String> tokens, double weight) {
        for (String token : tokens) {
            tf.put(token, tf.getOrDefault(token, 0.0) + weight);
        }
    }

    /**
     * 中文按字符 bigram 切分，英文/数字按连续词项切分；单字保留。
     */
    private static List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return tokens;
        }
        StringBuilder word = new StringBuilder();
        StringBuilder chinese = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isChinese(c)) {
                flushWord(tokens, word);
                chinese.append(c);
            } else if (Character.isLetterOrDigit(c)) {
                flushChinese(tokens, chinese);
                word.append(c);
            } else {
                flushWord(tokens, word);
                flushChinese(tokens, chinese);
            }
        }
        flushWord(tokens, word);
        flushChinese(tokens, chinese);
        return tokens;
    }

    private static boolean isChinese(char c) {
        return c >= '\u4e00' && c <= '\u9fff';
    }

    private static void flushWord(List<String> tokens, StringBuilder word) {
        if (word.length() == 0) {
            return;
        }
        String value = word.toString();
        if (value.length() >= 2) {
            tokens.add(value);
        }
        word.setLength(0);
    }

    private static void flushChinese(List<String> tokens, StringBuilder chinese) {
        int len = chinese.length();
        if (len == 0) {
            return;
        }
        if (len == 1) {
            tokens.add(chinese.toString());
        } else {
            for (int i = 0; i + 1 < len; i++) {
                tokens.add(chinese.substring(i, i + 2));
            }
        }
        chinese.setLength(0);
    }

    private static List<String> splitKeywords(String keywords) {
        List<String> result = new ArrayList<>();
        if (keywords == null || keywords.trim().isEmpty()) {
            return result;
        }
        for (String part : KEYWORD_SPLIT.split(keywords)) {
            String trimmed = part.trim().toLowerCase(Locale.ROOT);
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
        return result;
    }

    // --------------------------- 校验与序列化 ---------------------------

    private static class KnowledgeInput {
        String category;
        String title;
        String content;
        String keywords;
        int sortOrder;
    }

    private KnowledgeInput validate(Map<String, Object> body) {
        if (body == null) {
            throw Validation.error("body", "body", "请求体不能为空");
        }
        KnowledgeInput input = new KnowledgeInput();
        input.category = Validation.text(stringValue(body.get("category")), "body", "category",
                1, MAX_CATEGORY, "分类");
        input.title = Validation.text(stringValue(body.get("title")), "body", "title",
                1, MAX_TITLE, "标题");
        input.content = Validation.text(stringValue(body.get("content")), "body", "content",
                1, MAX_CONTENT, "正文内容");
        String keywords = stringValue(body.get("keywords"));
        if (keywords == null) {
            input.keywords = "";
        } else {
            String trimmed = keywords.trim();
            if (trimmed.length() > MAX_KEYWORDS) {
                throw Validation.error("body", "keywords", "关键词长度不能超过 " + MAX_KEYWORDS + " 个字符");
            }
            input.keywords = trimmed;
        }
        input.sortOrder = parseSortOrder(body.get("sort_order"));
        return input;
    }

    private static String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static int parseSortOrder(Object raw) {
        if (raw == null || (raw instanceof String && ((String) raw).trim().isEmpty())) {
            return 0;
        }
        int value;
        if (raw instanceof Number) {
            double d = ((Number) raw).doubleValue();
            if (d != Math.rint(d)) {
                throw Validation.error("body", "sort_order", "排序号必须是整数");
            }
            value = (int) d;
        } else if (raw instanceof String) {
            try {
                value = Integer.parseInt(((String) raw).trim());
            } catch (NumberFormatException e) {
                throw Validation.error("body", "sort_order", "排序号必须是整数");
            }
        } else {
            throw Validation.error("body", "sort_order", "排序号必须是整数");
        }
        if (value < 0 || value > MAX_SORT_ORDER) {
            throw Validation.error("body", "sort_order", "排序号必须在 0 到 " + MAX_SORT_ORDER + " 之间");
        }
        return value;
    }

    private Map<String, Object> item(Map<String, Object> row) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", str(row, "id"));
        item.put("category", str(row, "category"));
        item.put("title", str(row, "title"));
        item.put("content", str(row, "content"));
        item.put("keywords", str(row, "keywords"));
        item.put("sort_order", sortOrder(row));
        item.put("created_at", str(row, "created_at"));
        item.put("updated_at", str(row, "updated_at"));
        return item;
    }

    private static int sortOrder(Map<String, Object> row) {
        return Jdbc.intOf(row, "sort_order");
    }

    private static String str(Map<String, Object> row, String key) {
        return Jdbc.strOf(row, key);
    }
}
