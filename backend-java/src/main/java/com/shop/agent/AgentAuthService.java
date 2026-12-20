package com.shop.agent;

import java.util.Map;

import org.springframework.stereotype.Service;

import com.shop.config.AppConfig;
import com.shop.db.Db;
import com.shop.db.Jdbc;
import com.shop.security.SecurityService;
import com.shop.util.Utils;

/**
 * 智能体机器鉴权：Bearer Token 与客户/卖家账号体系隔离，库中只存 SHA-256 摘要（FR-002 / NFR-003）。
 */
@Service
public class AgentAuthService {

    private final Db db;
    private final SecurityService security;

    public AgentAuthService(Db db, SecurityService security) {
        this.db = db;
        this.security = security;
    }

    public AgentIdentity require(String authorization, String apiVersionHeader) {
        requireVersion(apiVersionHeader);
        String token = bearerToken(authorization);
        if (token.isEmpty()) {
            throw AgentException.unauthorized("缺少 Authorization: Bearer <token>");
        }
        if (token.length() > 512) {
            throw AgentException.unauthorized("Bearer Token 格式不正确");
        }
        String hash = security.sha256Hex(token);
        Map<String, Object> client = db.read(conn -> Jdbc.queryOne(conn,
                "SELECT * FROM agent_client WHERE api_key_hash = ? AND status = 'ACTIVE'", hash));
        if (client == null) {
            throw AgentException.unauthorized("Bearer Token 无效或已吊销");
        }
        String agentId = Jdbc.strOf(client, "id");
        // 审计：记录最近调用时间，失败不影响主流程（NFR-009）
        try {
            db.transaction(conn -> Jdbc.update(conn,
                    "UPDATE agent_client SET last_used_at = ? WHERE id = ?", Utils.nowIso(), agentId));
        } catch (RuntimeException ignore) {
            // 忽略审计写入失败
        }
        return new AgentIdentity(agentId, Jdbc.strOf(client, "name"), Jdbc.strOf(client, "capabilities"));
    }

    private void requireVersion(String apiVersionHeader) {
        if (apiVersionHeader == null || apiVersionHeader.trim().isEmpty()) {
            throw AgentException.invalidParams(
                    "缺少 API-Version 请求头，当前仅支持 " + AppConfig.AGENT_API_VERSION,
                    "$.headers.API-Version");
        }
        if (!AppConfig.AGENT_API_VERSION.equals(apiVersionHeader.trim())) {
            throw AgentException.invalidParams(
                    "不支持的 API-Version，当前仅支持 " + AppConfig.AGENT_API_VERSION,
                    "$.headers.API-Version");
        }
    }

    private String bearerToken(String authorization) {
        if (authorization == null) {
            return "";
        }
        String value = authorization.trim();
        if (value.length() < 7 || !value.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return "";
        }
        return value.substring(7).trim();
    }

    /** 已认证的智能体身份。 */
    public static final class AgentIdentity {

        public final String id;
        public final String name;
        public final String capabilities;

        AgentIdentity(String id, String name, String capabilities) {
            this.id = id;
            this.name = name;
            this.capabilities = capabilities;
        }
    }
}