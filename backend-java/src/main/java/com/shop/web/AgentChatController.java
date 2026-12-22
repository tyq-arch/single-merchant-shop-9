package com.shop.web;

import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.shop.agent.AgentAuthService;
import com.shop.agent.AgentAuthService.AgentIdentity;
import com.shop.agent.AgentException;
import com.shop.agent.AgentIdempotencyService;
import com.shop.agent.AgentIdempotencyService.AgentResult;
import com.shop.agent.ChatService;
import com.shop.config.AppConfig;

/**
 * ACP 阶段 4：商家智能体答疑 {@code POST /api/agent/chat}（FR-030）。
 *
 * <p>与其它智能体接口一致的机器鉴权、API-Version 与 Idempotency-Key 约定；
 * 只答疑、不下单（FR-033）。
 */
@RestController
public class AgentChatController {

    private final AgentAuthService auth;
    private final ChatService chatService;
    private final AgentIdempotencyService idempotency;

    public AgentChatController(AgentAuthService auth, ChatService chatService,
                               AgentIdempotencyService idempotency) {
        this.auth = auth;
        this.chatService = chatService;
        this.idempotency = idempotency;
    }

    /** 商家智能体答疑：请求 session_id + question + context，响应 answer 与涉及的 products。 */
    @PostMapping("/api/agent/chat")
    public ResponseEntity<Map<String, Object>> chat(
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "API-Version", required = false) String apiVersion,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        AgentIdentity agent = auth.require(authorization, apiVersion);
        requireIdempotencyKey(idempotencyKey);
        AgentResult result = idempotency.execute(agent.id, idempotencyKey, "POST", "/api/agent/chat", 200,
                () -> chatService.chat(agent.id, body));
        return respond(result);
    }

    /** 协议要求所有 POST 必带 Idempotency-Key。 */
    private void requireIdempotencyKey(String key) {
        if (key == null || key.trim().isEmpty()) {
            throw AgentException.invalidParams(
                    "缺少 Idempotency-Key 请求头（UUID，≤255 字符）", "Idempotency-Key");
        }
    }

    private ResponseEntity<Map<String, Object>> respond(AgentResult result) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("API-Version", AppConfig.AGENT_API_VERSION);
        if (result.replayed) {
            headers.set("Idempotent-Replayed", "true");
        }
        return ResponseEntity.status(result.status).headers(headers).body(result.body);
    }
}
