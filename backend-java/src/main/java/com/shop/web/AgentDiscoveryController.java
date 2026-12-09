package com.shop.web;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.shop.config.AppConfig;

/**
 * ACP 发现文档：声明能力与端点（FR-001 / AC-001）。
 */
@RestController
public class AgentDiscoveryController {

    /** 幂等记录有效期，与 AgentIdempotencyService 保持一致（24 小时）。 */
    private static final int IDEMPOTENCY_TTL_SECONDS = 24 * 3600;

    @GetMapping("/.well-known/acp.json")
    public Map<String, Object> discovery() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("name", "single-merchant-shop");
        doc.put("protocol", "acp");
        doc.put("api_version", AppConfig.AGENT_API_VERSION);

        Map<String, Object> auth = new LinkedHashMap<>();
        auth.put("scheme", "Bearer");
        doc.put("auth", auth);

        Map<String, Object> idempotency = new LinkedHashMap<>();
        idempotency.put("header", "Idempotency-Key");
        idempotency.put("ttl_seconds", IDEMPOTENCY_TTL_SECONDS);
        doc.put("idempotency", idempotency);

        List<Map<String, Object>> capabilities = new ArrayList<>();
        capabilities.add(capability("product_feed", "/api/agent/feed"));
        capabilities.add(capability("carts", "/carts"));
        doc.put("capabilities", capabilities);
        return doc;
    }

    private Map<String, Object> capability(String name, String endpoint) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("name", name);
        item.put("endpoint", endpoint);
        return item;
    }
}