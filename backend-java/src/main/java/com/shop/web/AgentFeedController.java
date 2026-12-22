package com.shop.web;

import com.shop.agent.AgentAuthService;
import com.shop.agent.AgentException;
import com.shop.agent.AgentFeedService;
import com.shop.config.AppConfig;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * ACP 阶段 1：商品 feed 端点（FR-009 ~ FR-013）。
 *
 * <p>{@code GET /api/agent/feed?page=&size=}，仅返回在售商品；size 硬上限 100。
 */
@RestController
public class AgentFeedController {

    private final AgentAuthService auth;
    private final AgentFeedService feedService;
    private final PublicBaseUrl publicBaseUrl;

    public AgentFeedController(AgentAuthService auth, AgentFeedService feedService,
                               PublicBaseUrl publicBaseUrl) {
        this.auth = auth;
        this.feedService = feedService;
        this.publicBaseUrl = publicBaseUrl;
    }

    @GetMapping("/api/agent/feed")
    public ResponseEntity<Map<String, Object>> feed(
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "API-Version", required = false) String apiVersion) {
        auth.require(authorization, apiVersion);
        int current = parseInt(page, "page", 1, 1, Integer.MAX_VALUE);
        int pageSize = parseInt(size, "size", 50, 1, AgentFeedService.MAX_PAGE_SIZE);

        HttpHeaders headers = new HttpHeaders();
        headers.set("API-Version", AppConfig.AGENT_API_VERSION);
        String baseUrl = publicBaseUrl.resolve();
        return ResponseEntity.ok().headers(headers).body(feedService.feed(current, pageSize, baseUrl));
    }

    private int parseInt(String raw, String param, int fallback, int min, int max) {
        if (raw == null || raw.trim().isEmpty()) {
            return fallback;
        }
        int value;
        try {
            value = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw AgentException.invalidParams(param + " 必须为整数", param);
        }
        if (value < min || value > max) {
            String range = max == Integer.MAX_VALUE ? "大于等于 " + min : min + " 到 " + max;
            throw AgentException.invalidParams(param + " 必须在 " + range + " 之间", param);
        }
        return value;
    }
}
