package com.shop.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shop.db.Db;
import com.shop.db.Jdbc;
import com.shop.util.Utils;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * Idempotency-Key 幂等：同一智能体的同一 key 重复请求返回缓存响应，
 * 并标记 {@code Idempotent-Replayed: true}（FR-003 / NFR-004）。
 */
@Service
public class AgentIdempotencyService {

    private static final int TTL_SECONDS = 24 * 3600;
    private static final int MAX_KEY_LENGTH = 255;

    private final Db db;
    private final ObjectMapper json;

    public AgentIdempotencyService(Db db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    /** 执行一次可能产生副作用的操作；带幂等键时先查缓存。 */
    public AgentResult execute(String agentId, String idemKey, String method, String path,
                               int successStatus, Action action) {
        String key = idemKey == null ? "" : idemKey.trim();
        if (key.isEmpty()) {
            return new AgentResult(run(action), successStatus, false);
        }
        if (key.length() > MAX_KEY_LENGTH) {
            throw AgentException.invalidParams(
                    "Idempotency-Key 长度不能超过 " + MAX_KEY_LENGTH + " 个字符", "Idempotency-Key");
        }

        AgentResult cached = replay(agentId, key);
        if (cached != null) {
            return cached;
        }

        Map<String, Object> body = run(action);
        String now = Utils.nowIso();
        try {
            db.transaction(conn -> Jdbc.update(conn,
                    "INSERT INTO agent_idempotency (id, agent_id, idem_key, method, path, status_code, "
                            + "response_body, created_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    Utils.newId(), agentId, key, method, path, successStatus,
                    write(body), now, AgentTime.db(Utils.now().plusSeconds(TTL_SECONDS))));
        } catch (RuntimeException e) {
            // 并发下另一请求已写入同一 key：按重复请求处理
            AgentResult raced = replay(agentId, key);
            if (raced != null) {
                return raced;
            }
            throw e;
        }
        return new AgentResult(body, successStatus, false);
    }

    private AgentResult replay(String agentId, String key) {
        Map<String, Object> row = db.read(conn -> Jdbc.queryOne(conn,
                "SELECT * FROM agent_idempotency WHERE agent_id = ? AND idem_key = ?", agentId, key));
        if (row == null) {
            return null;
        }
        if (AgentTime.isExpired(Jdbc.strOf(row, "expires_at"), Utils.nowIso())) {
            db.transaction(conn -> Jdbc.update(conn,
                    "DELETE FROM agent_idempotency WHERE id = ?", Jdbc.strOf(row, "id")));
            return null;
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> body = json.readValue(Jdbc.strOf(row, "response_body"), Map.class);
            return new AgentResult(body, Jdbc.intOf(row, "status_code"), true);
        } catch (Exception e) {
            return null;
        }
    }

    private Map<String, Object> run(Action action) {
        try {
            return action.run();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("智能体接口执行失败", e);
        }
    }

    private String write(Map<String, Object> body) {
        try {
            return json.writeValueAsString(body);
        } catch (Exception e) {
            throw new IllegalStateException("幂等响应序列化失败", e);
        }
    }

    /** 可能抛出受检异常的写操作。 */
    public interface Action {
        Map<String, Object> run() throws Exception;
    }

    /** 统一响应封装：响应体、HTTP 状态、是否幂等重放。 */
    public static final class AgentResult {

        public final Map<String, Object> body;
        public final int status;
        public final boolean replayed;

        AgentResult(Map<String, Object> body, int status, boolean replayed) {
            this.body = body;
            this.status = status;
            this.replayed = replayed;
        }
    }
}
