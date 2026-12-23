package com.shop.web;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.shop.config.AppConfig;

/**
 * ACP 发现文档：声明协议版本、传输方式、能力与端点（FR-001 / AC-001）。
 *
 * <p>结构对齐《智能体接入协议》：protocol / transports / capabilities.services / endpoints。
 */
@RestController
public class AgentDiscoveryController {

    private final PublicBaseUrl publicBaseUrl;

    public AgentDiscoveryController(PublicBaseUrl publicBaseUrl) {
        this.publicBaseUrl = publicBaseUrl;
    }

    @GetMapping("/.well-known/acp.json")
    public Map<String, Object> discovery() {
        String baseUrl = publicBaseUrl.resolve();

        Map<String, Object> protocol = new LinkedHashMap<>();
        protocol.put("name", "acp");
        protocol.put("supported_versions", Arrays.asList(AppConfig.AGENT_API_VERSION));

        Map<String, Object> capabilities = new LinkedHashMap<>();
        capabilities.put("services", Arrays.asList("product_feed", "carts", "checkout", "chat"));

        Map<String, Object> endpoints = new LinkedHashMap<>();
        endpoints.put("product_feed", baseUrl + "/api/agent/feed");
        endpoints.put("carts", baseUrl + "/carts");
        endpoints.put("checkout", baseUrl + "/checkout_sessions");
        endpoints.put("chat", baseUrl + "/api/agent/chat");
        // 兼容本地阶段4文档中使用的 agent_url 字段名
        endpoints.put("agent_url", baseUrl + "/api/agent/chat");

        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("name", "single-merchant-shop");
        doc.put("protocol", protocol);
        doc.put("transports", Arrays.asList("rest"));
        doc.put("capabilities", capabilities);
        doc.put("endpoints", endpoints);
        return doc;
    }
}
