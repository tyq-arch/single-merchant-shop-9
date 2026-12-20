package com.shop.web;

import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import com.shop.agent.AgentAuthService;
import com.shop.agent.AgentAuthService.AgentIdentity;
import com.shop.agent.AgentCheckoutService;
import com.shop.agent.AgentException;
import com.shop.agent.AgentIdempotencyService;
import com.shop.agent.AgentIdempotencyService.AgentResult;
import com.shop.config.AppConfig;

/**
 * ACP 阶段 3：结算下单五端点（创建/更新/检索/完成/取消）。
 *
 * <p>机器鉴权走 Bearer Token；所有 POST 必带 Idempotency-Key；响应统一带 API-Version。
 */
@RestController
public class AgentCheckoutController {

    private final AgentAuthService auth;
    private final AgentCheckoutService checkoutService;
    private final AgentIdempotencyService idempotency;

    public AgentCheckoutController(AgentAuthService auth, AgentCheckoutService checkoutService,
                                   AgentIdempotencyService idempotency) {
        this.auth = auth;
        this.checkoutService = checkoutService;
        this.idempotency = idempotency;
    }

    /** 创建结算会话，返回 201 权威状态。 */
    @PostMapping("/checkout_sessions")
    public ResponseEntity<Map<String, Object>> create(
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "API-Version", required = false) String apiVersion,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        AgentIdentity agent = auth.require(authorization, apiVersion);
        requireIdempotencyKey(idempotencyKey);
        String baseUrl = baseUrl();
        AgentResult result = idempotency.execute(agent.id, idempotencyKey, "POST", "/checkout_sessions", 201,
                () -> checkoutService.create(agent.id, body, baseUrl));
        return respond(result);
    }

    /** 更新结算会话（改数量/增删商品），返回 200 权威状态。 */
    @PostMapping("/checkout_sessions/{sessionId}")
    public ResponseEntity<Map<String, Object>> update(
            @PathVariable String sessionId,
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "API-Version", required = false) String apiVersion,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        AgentIdentity agent = auth.require(authorization, apiVersion);
        requireIdempotencyKey(idempotencyKey);
        String baseUrl = baseUrl();
        AgentResult result = idempotency.execute(agent.id, idempotencyKey, "POST",
                "/checkout_sessions/" + sessionId, 200,
                () -> checkoutService.update(agent.id, sessionId, body, baseUrl));
        return respond(result);
    }

    /** 检索结算会话权威状态。 */
    @GetMapping("/checkout_sessions/{sessionId}")
    public ResponseEntity<Map<String, Object>> get(
            @PathVariable String sessionId,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "API-Version", required = false) String apiVersion) {
        AgentIdentity agent = auth.require(authorization, apiVersion);
        return respond(checkoutService.get(agent.id, sessionId, baseUrl()), 200, false);
    }

    /** 完成下单：校验并直扣库存、生成订单、返回 order 对象。 */
    @PostMapping("/checkout_sessions/{sessionId}/complete")
    public ResponseEntity<Map<String, Object>> complete(
            @PathVariable String sessionId,
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "API-Version", required = false) String apiVersion,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        AgentIdentity agent = auth.require(authorization, apiVersion);
        requireIdempotencyKey(idempotencyKey);
        String baseUrl = baseUrl();
        AgentResult result = idempotency.execute(agent.id, idempotencyKey, "POST",
                "/checkout_sessions/" + sessionId + "/complete", 200,
                () -> checkoutService.complete(agent.id, sessionId, body, baseUrl));
        return respond(result);
    }

    /** 取消结算会话；终态返回 405 SESSION_NOT_CANCELABLE。 */
    @PostMapping("/checkout_sessions/{sessionId}/cancel")
    public ResponseEntity<Map<String, Object>> cancel(
            @PathVariable String sessionId,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "API-Version", required = false) String apiVersion,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        AgentIdentity agent = auth.require(authorization, apiVersion);
        requireIdempotencyKey(idempotencyKey);
        String baseUrl = baseUrl();
        AgentResult result = idempotency.execute(agent.id, idempotencyKey, "POST",
                "/checkout_sessions/" + sessionId + "/cancel", 200,
                () -> checkoutService.cancel(agent.id, sessionId, baseUrl));
        return respond(result);
    }

    /** 协议要求所有 POST 必带 Idempotency-Key。 */
    private void requireIdempotencyKey(String key) {
        if (key == null || key.trim().isEmpty()) {
            throw AgentException.invalidParams(
                    "缺少 Idempotency-Key 请求头（UUID，≤255 字符）", "Idempotency-Key");
        }
    }

    private String baseUrl() {
        return ServletUriComponentsBuilder.fromCurrentContextPath().build().toUriString();
    }

    private ResponseEntity<Map<String, Object>> respond(AgentResult result) {
        return respond(result.body, result.status, result.replayed);
    }

    private ResponseEntity<Map<String, Object>> respond(Map<String, Object> body, int status, boolean replayed) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("API-Version", AppConfig.AGENT_API_VERSION);
        if (replayed) {
            headers.set("Idempotent-Replayed", "true");
        }
        return ResponseEntity.status(status).headers(headers).body(body);
    }
}