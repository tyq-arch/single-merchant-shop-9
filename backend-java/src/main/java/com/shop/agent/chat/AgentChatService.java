package com.shop.agent.chat;

import com.shop.agent.AgentException;
import com.shop.db.Db;
import com.shop.db.Jdbc;
import com.shop.util.Utils;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * ACP 阶段 4：商家智能体。
 *
 * <p>只负责校验请求、组装内部契约并转发给 TS 智能体服务；真正的检索与
 * 大模型调用在 TS 侧完成。商家智能体只答疑，不直接下单。
 *
 * <p>同时把成功的问答写入 {@code agent_chat_message}：既用于审计，也在 TS
 * 侧内存会话丢失（例如服务重启）时恢复最近的多轮上下文。
 */
@Service
public class AgentChatService {

    private static final int MAX_QUESTION_CHARS = 2000;
    private static final int MAX_SESSION_ID_CHARS = 128;
    private static final int MAX_HISTORY_ITEMS = 20;

    private final AgentChatClient client;
    private final Db db;

    public AgentChatService(AgentChatClient client, Db db) {
        this.client = client;
        this.db = db;
    }

    public Map<String, Object> chat(String agentId, String idempotencyKey, Map<String, Object> body) {
        if (body == null) {
            throw AgentException.invalidParams("请求体不能为空", "body");
        }
        String question = str(body.get("question"));
        if (question == null || question.trim().isEmpty()) {
            throw AgentException.invalidParams("question 不能为空", "question");
        }
        if (question.length() > MAX_QUESTION_CHARS) {
            throw AgentException.invalidParams(
                    "question 不能超过 " + MAX_QUESTION_CHARS + " 个字符", "question");
        }

        String sessionId = str(body.get("session_id"));
        if (sessionId != null) {
            sessionId = sessionId.trim();
        }
        if (sessionId != null && sessionId.length() > MAX_SESSION_ID_CHARS) {
            throw AgentException.invalidParams(
                    "session_id 不能超过 " + MAX_SESSION_ID_CHARS + " 个字符", "session_id");
        }
        if (sessionId == null || sessionId.isEmpty()) {
            sessionId = "chat-" + Utils.newId();
        }

        Map<String, Object> context = safeContext(body.get("context"));
        if (!hasHistory(context)) {
            // 请求未带历史时，从已落库的消息里恢复多轮上下文（TS 侧重启后也能续聊）
            List<Object> stored = storedHistory(agentId, sessionId);
            if (!stored.isEmpty()) {
                context.put("history", stored);
            }
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("v", 1);
        payload.put("request_id", idempotencyKey);
        payload.put("trace_id", UUID.randomUUID().toString());
        payload.put("session_id", sessionId);
        payload.put("message", question.trim());
        payload.put("context", context);

        Map<String, Object> result = client.chat(payload);
        String answer = str(result.get("answer"));
        if (answer == null || answer.trim().isEmpty()) {
            throw new AgentException(502, "LLM_UNAVAILABLE", "商家智能体未返回有效回答");
        }

        String finalSessionId = result.get("session_id") != null
                ? str(result.get("session_id")) : sessionId;
        persistMessages(agentId, finalSessionId, question.trim(), answer);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("session_id", finalSessionId);
        response.put("answer", answer);
        response.put("citations", result.get("citations") != null
                ? result.get("citations") : Collections.emptyList());

        String productId = str(context.get("product_id"));
        if (productId != null && !productId.isEmpty()) {
            Map<String, Object> product = findProduct(productId);
            if (product != null) {
                response.put("products", Collections.singletonList(product));
            }
        }
        return response;
    }

    /** 只透传商品 id 和有限长度的历史，避免客户端塞入无关字段。 */
    @SuppressWarnings("unchecked")
    private Map<String, Object> safeContext(Object rawContext) {
        Map<String, Object> safe = new LinkedHashMap<>();
        if (!(rawContext instanceof Map)) {
            return safe;
        }
        Map<String, Object> context = (Map<String, Object>) rawContext;

        String productId = str(context.get("product_id"));
        if (productId != null && !productId.trim().isEmpty()) {
            safe.put("product_id", productId.trim());
        }

        Object history = context.get("history");
        if (history instanceof List) {
            List<Object> trimmed = new ArrayList<>();
            for (Object item : (List<Object>) history) {
                if (trimmed.size() >= MAX_HISTORY_ITEMS) {
                    break;
                }
                trimmed.add(item);
            }
            safe.put("history", trimmed);
        }
        return safe;
    }

    private boolean hasHistory(Map<String, Object> context) {
        Object history = context.get("history");
        return history instanceof List && !((List<?>) history).isEmpty();
    }

    private void persistMessages(String agentId, String sessionId, String question, String answer) {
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
    private List<Object> storedHistory(String agentId, String sessionId) {
        List<Map<String, Object>> rows = db.read(conn -> Jdbc.query(conn,
                "SELECT role, content FROM agent_chat_message WHERE session_id = ? AND agent_id = ? "
                        + "ORDER BY created_at DESC, rowid DESC LIMIT ?",
                sessionId, agentId, MAX_HISTORY_ITEMS));
        Collections.reverse(rows);
        List<Object> turns = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> turn = new LinkedHashMap<>();
            turn.put("role", Jdbc.strOf(row, "role"));
            turn.put("content", Jdbc.strOf(row, "content"));
            turns.add(turn);
        }
        return turns;
    }

    private Map<String, Object> findProduct(String productId) {
        Map<String, Object> product = db.read(conn -> Jdbc.queryOne(conn,
                "SELECT id, name, price_cents, status FROM product WHERE id = ?", productId));
        if (product == null) {
            return null;
        }
        Map<String, Object> brief = new LinkedHashMap<>();
        brief.put("id", Jdbc.strOf(product, "id"));
        brief.put("name", Jdbc.strOf(product, "name"));
        brief.put("price_cents", Jdbc.intOf(product, "price_cents"));
        brief.put("status", Jdbc.strOf(product, "status"));
        return brief;
    }

    private String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
