package com.shop.web;

import com.shop.agent.AgentAuthService;
import com.shop.agent.AgentAuthService.AgentIdentity;
import com.shop.agent.AgentCartService;
import com.shop.agent.AgentException;
import com.shop.agent.AgentIdempotencyService;
import com.shop.agent.AgentIdempotencyService.AgentResult;
import com.shop.config.AppConfig;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.Map;

/**
 * ACP 阶段 2：智能体购物车四端点。
 *
 * <p>机器鉴权走 Bearer Token；写操作支持 Idempotency-Key；响应统一带 API-Version。
 */
@RestController
public class AgentCartController {

    private final AgentAuthService auth;
    private final AgentCartService cartService;
    private final AgentIdempotencyService idempotency;

    public AgentCartController(AgentAuthService auth, AgentCartService cartService,
                               AgentIdempotencyService idempotency) {
        this.auth = auth;
        this.cartService = cartService;
        this.idempotency = idempotency;
    }

    /** 创建购物车；`buyer.customer_id` + `sync_web_cart` 可同时映射到 Web 购物车。 */
    @PostMapping("/carts")
    public ResponseEntity<Map<String, Object>> createCart(
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "API-Version", required = false) String apiVersion,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        AgentIdentity agent = auth.require(authorization, apiVersion);
        requireIdempotencyKey(idempotencyKey);
        String baseUrl = baseUrl();
        AgentResult result = idempotency.execute(agent.id, idempotencyKey, "POST", "/carts", 201,
                () -> cartService.create(agent.id, body, baseUrl));
        return respond(result);
    }

    /** 检索购物车与估算价格。 */
    @GetMapping("/carts/{cartId}")
    public ResponseEntity<Map<String, Object>> getCart(
            @PathVariable String cartId,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "API-Version", required = false) String apiVersion) {
        AgentIdentity agent = auth.require(authorization, apiVersion);
        return respond(cartService.get(agent.id, cartId, baseUrl()), 200, false);
    }

    /** 全量替换购物车明细；绑定客户时同步覆盖其 Web 购物车。 */
    @PutMapping("/carts/{cartId}")
    public ResponseEntity<Map<String, Object>> replaceCart(
            @PathVariable String cartId,
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "API-Version", required = false) String apiVersion,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        AgentIdentity agent = auth.require(authorization, apiVersion);
        String baseUrl = baseUrl();
        AgentResult result = idempotency.execute(agent.id, idempotencyKey, "PUT", "/carts/" + cartId, 200,
                () -> cartService.replace(agent.id, cartId, body, baseUrl));
        return respond(result);
    }

    /** 取消购物车；不影响客户 Web 购物车中的商品。 */
    @PostMapping("/carts/{cartId}/cancel")
    public ResponseEntity<Map<String, Object>> cancelCart(
            @PathVariable String cartId,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "API-Version", required = false) String apiVersion,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        AgentIdentity agent = auth.require(authorization, apiVersion);
        requireIdempotencyKey(idempotencyKey);
        String baseUrl = baseUrl();
        AgentResult result = idempotency.execute(agent.id, idempotencyKey, "POST",
                "/carts/" + cartId + "/cancel", 200, () -> cartService.cancel(agent.id, cartId, baseUrl));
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
