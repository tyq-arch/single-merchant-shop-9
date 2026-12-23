package com.shop.web;

import com.shop.agent.AgentAuthService;
import com.shop.agent.AgentAuthService.AgentIdentity;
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
import java.util.UUID;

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
        // 平台“测试连接”探测 chat 时不带 Idempotency-Key；chat 只答疑、不产生下单副作用，
        // 因此缺省时直接处理，带 key 时仍完整走幂等缓存与重放。
        if (idempotencyKey == null || idempotencyKey.trim().isEmpty()) {
            Map<String, Object> answer = chatService.chat(agent.id,
                    "auto-" + UUID.randomUUID(), body);
            return respond(new AgentResult(answer, 200, false));
        }
        AgentResult result = idempotency.execute(agent.id, idempotencyKey, "POST",
                "/api/agent/chat", 200, () -> chatService.chat(agent.id, idempotencyKey, body));
        return respond(result);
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
