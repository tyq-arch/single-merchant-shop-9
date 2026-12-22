package com.shop.agent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.shop.db.Db;
import com.shop.db.Jdbc;
import com.shop.util.Utils;

/**
 * 阶段 4：商家智能体答疑（FR-030 / FR-032 / FR-033）。
 *
 * <p>职责边界：只做「入参校验 → 组装提示词 → 调模型 → 留存问答」，
 * 不介入下单链路（FR-033）。模型与知识库分别由 {@link LlmClient}、
 * {@link KnowledgeBaseRetriever} 提供，本期均为占位实现。
 */
@Service
public class ChatService {

    private static final int MAX_QUESTION = 2000;
    private static final int MAX_HISTORY = 20;
    private static final int MAX_HISTORY_CONTENT = 2000;
    private static final int MAX_ID_LENGTH = 128;

    private final Db db;
    private final LlmClient llm;
    private final KnowledgeBaseRetriever knowledgeBase;

    public ChatService(Db db, LlmClient llm, KnowledgeBaseRetriever knowledgeBase) {
        this.db = db;
        this.llm = llm;
        this.knowledgeBase = knowledgeBase;
    }

    /**
     * 回答一次咨询。
     *
     * @param agentId 已认证的智能体 id
     * @param body    请求体：session_id、question、context{product_id, history}
     */
    public Map<String, Object> chat(String agentId, Map<String, Object> body) {
        if (body == null) {
            throw AgentException.invalidParams("请求体不能为空", "body");
        }
        String question = requireText(body.get("question"), "question", MAX_QUESTION);
        String sessionId = optionalText(body.get("session_id"), "session_id", MAX_ID_LENGTH);
        if (sessionId == null) {
            sessionId = "chat-" + Utils.newId();
        }
        Map<String, Object> context = optionalMap(body.get("context"));
        String productId = optionalText(context.get("product_id"), "context.product_id", MAX_ID_LENGTH);
        List<String[]> history = history(context.get("history"));
        if (history.isEmpty()) {
            // 请求未带历史时，从已落库的会话消息里恢复多轮上下文
            history = storedHistory(agentId, sessionId);
        }

        Map<String, Object> product = productId == null ? null : db.read(conn -> Jdbc.queryOne(conn,
                "SELECT * FROM product WHERE id = ?", productId));
        List<String> snippets = knowledgeBase.retrieve(question, context);

        String answer = llm.complete(systemPrompt(product, snippets), userPrompt(question, history));
        persist(agentId, sessionId, question, answer);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("session_id", sessionId);
        result.put("answer", answer);
        if (product != null) {
            result.put("products", Collections.singletonList(productBrief(product)));
        }
        return result;
    }

    // --------------------------- 提示词 ---------------------------

    private String systemPrompt(Map<String, Object> product, List<String> snippets) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("你是「单商家在线购物系统」的商家智能体，只负责回答商品定制、售后政策、规格细节等咨询；")
                .append("不替顾客下单，不臆造商品信息，不承诺系统不具备的能力。回答使用简体中文，简洁准确；")
                .append("资料不足时明确说明，并建议顾客回到商城页面查看或联系商家。");

        if (product != null) {
            prompt.append("\n\n[商品资料]")
                    .append("\n名称：").append(Jdbc.strOf(product, "name"))
                    .append("\n价格：").append(amount(Jdbc.intOf(product, "price_cents"))).append(" 元")
                    .append("\n库存：").append(Jdbc.intOf(product, "stock")).append(" 件")
                    .append("\n状态：").append(Jdbc.strOf(product, "status"));
            String description = stripHtml(Jdbc.strOf(product, "description"));
            if (description != null && !description.isEmpty()) {
                prompt.append("\n描述：").append(truncate(description, 1500));
            }
        }

        if (snippets != null && !snippets.isEmpty()) {
            prompt.append("\n\n[知识库片段]");
            for (String snippet : snippets) {
                if (snippet != null && !snippet.trim().isEmpty()) {
                    prompt.append("\n- ").append(truncate(snippet.trim(), 1000));
                }
            }
        }
        return prompt.toString();
    }

    private String userPrompt(String question, List<String[]> history) {
        StringBuilder prompt = new StringBuilder();
        if (!history.isEmpty()) {
            prompt.append("[历史对话]");
            for (String[] turn : history) {
                prompt.append("\n").append(turn[0]).append("：").append(turn[1]);
            }
            prompt.append("\n\n");
        }
        prompt.append("[当前问题]\n").append(question);
        return prompt.toString();
    }

    // --------------------------- 留存 ---------------------------

    private void persist(String agentId, String sessionId, String question, String answer) {
        db.transaction(conn -> {
            String now = Utils.nowIso();
            Jdbc.update(conn,
                    "INSERT INTO agent_chat_message (id, session_id, agent_id, role, content, created_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?)",
                    Utils.newId(), sessionId, agentId, "user", question, now);
            Jdbc.update(conn,
                    "INSERT INTO agent_chat_message (id, session_id, agent_id, role, content, created_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?)",
                    Utils.newId(), sessionId, agentId, "assistant", answer, now);
            return null;
        });
    }

    /** 从 agent_chat_message 恢复最近若干轮对话，按时间正序返回。 */
    private List<String[]> storedHistory(String agentId, String sessionId) {
        List<Map<String, Object>> rows = db.read(conn -> Jdbc.query(conn,
                "SELECT role, content FROM agent_chat_message WHERE session_id = ? AND agent_id = ? "
                        + "ORDER BY created_at DESC, rowid DESC LIMIT ?",
                sessionId, agentId, MAX_HISTORY));
        Collections.reverse(rows);
        List<String[]> turns = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            String role = "assistant".equals(Jdbc.strOf(row, "role")) ? "商家" : "顾客";
            turns.add(new String[]{role,
                    truncate(Jdbc.strOf(row, "content"), MAX_HISTORY_CONTENT)});
        }
        return turns;
    }

    // --------------------------- 工具 ---------------------------

    private Map<String, Object> productBrief(Map<String, Object> product) {
        Map<String, Object> brief = new LinkedHashMap<>();
        brief.put("id", Jdbc.strOf(product, "id"));
        brief.put("name", Jdbc.strOf(product, "name"));
        brief.put("price_cents", Jdbc.intOf(product, "price_cents"));
        brief.put("status", Jdbc.strOf(product, "status"));
        return brief;
    }

    private String requireText(Object raw, String field, int maxLength) {
        String text = optionalText(raw, field, maxLength);
        if (text == null) {
            throw AgentException.invalidParams(field + " 不能为空", field);
        }
        return text;
    }

    private String optionalText(Object raw, String field, int maxLength) {
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof String)) {
            throw AgentException.invalidParams(field + " 必须是字符串", field);
        }
        String text = ((String) raw).trim();
        if (text.isEmpty()) {
            return null;
        }
        if (text.length() > maxLength) {
            throw AgentException.invalidParams(field + " 长度不能超过 " + maxLength + " 个字符", field);
        }
        return text;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> optionalMap(Object raw) {
        if (raw == null) {
            return Collections.emptyMap();
        }
        if (!(raw instanceof Map)) {
            throw AgentException.invalidParams("context 必须是对象", "context");
        }
        return (Map<String, Object>) raw;
    }

    /** history 仅接受 [{role, content}]，最多 20 轮，超长内容截断。 */
    private List<String[]> history(Object raw) {
        if (raw == null) {
            return Collections.emptyList();
        }
        if (!(raw instanceof List)) {
            throw AgentException.invalidParams("context.history 必须是数组", "context.history");
        }
        List<?> list = (List<?>) raw;
        List<String[]> turns = new ArrayList<>();
        int start = Math.max(0, list.size() - MAX_HISTORY);
        for (int i = start; i < list.size(); i++) {
            Object element = list.get(i);
            if (!(element instanceof Map)) {
                continue;
            }
            Map<?, ?> turn = (Map<?, ?>) element;
            Object role = turn.get("role");
            Object content = turn.get("content");
            if (!(content instanceof String) || ((String) content).trim().isEmpty()) {
                continue;
            }
            String label = "assistant".equals(role) ? "商家" : "顾客";
            turns.add(new String[]{label, truncate(((String) content).trim(), MAX_HISTORY_CONTENT)});
        }
        return turns;
    }

    private String amount(int cents) {
        return String.format(java.util.Locale.ROOT, "%.2f", cents / 100.0);
    }

    private String stripHtml(String html) {
        if (html == null) {
            return null;
        }
        return html.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
    }

    private String truncate(String text, int maxLength) {
        return text.length() > maxLength ? text.substring(0, maxLength) + "…" : text;
    }
}
