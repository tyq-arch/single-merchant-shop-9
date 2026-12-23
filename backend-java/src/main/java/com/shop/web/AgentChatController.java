package com.shop.web;

import com.shop.agent.AgentAuthService;
import com.shop.agent.AgentAuthService.AgentIdentity;
import com.shop.agent.AgentException;
import com.shop.agent.AgentIdempotencyService;
import com.shop.agent.AgentIdempotencyService.AgentResult;
import com.shop.agent.chat.AgentChatService;
import com.shop.config.AppConfig;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * ACP 阶段 4：商家智能体入口。
 *
 * <p>对外只有一个端点；鉴权、幂等与错误对象沿用阶段 1-2 的约定，
 * 真正的检索与大模型调用由内部 TS 服务完成。
 */
@RestController
public class AgentChatController {

    private final AgentAuthService auth;
    private final AgentChatService chatService;
    private final AgentIdempotencyService idempotency;

    public AgentChatController(AgentAuthService auth, AgentChatService chatService,
                               AgentIdempotencyService idempotency) {
        this.auth = auth;
        this.chatService = chatService;
        this.idempotency = idempotency;
    }

    @PostMapping("/api/agent/chat")
    public ResponseEntity<Map<String, Object>> chat(
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "API-Version", required = false) String apiVersion,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        AgentIdentity agent = auth.require(authorization, apiVersion);
        requireIdempotencyKey(idempotencyKey);
        AgentResult result = idempotency.execute(agent.id, idempotencyKey, "POST",
                "/api/agent/chat", 200, () -> chatService.chat(agent.id, idempotencyKey, body));
        return respond(result);
    }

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
