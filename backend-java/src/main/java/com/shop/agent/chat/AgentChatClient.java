package com.shop.agent.chat;

import com.shop.agent.AgentException;
import com.shop.config.AppConfig;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

/**
 * Java → TS 商家智能体服务的内部 HTTP 客户端。
 *
 * <p>只走内网地址，带 {@code X-Internal-Token}；超时错误统一转成 ACP 的
 * {@code processing_error / LLM_UNAVAILABLE}。
 */
@Component
public class AgentChatClient {

    private final RestTemplate rest;
    private final String baseUrl;
    private final String internalToken;

    public AgentChatClient(AppConfig config) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(60000);
        this.rest = new RestTemplate(factory);
        this.baseUrl = config.getAgentServiceUrl();
        this.internalToken = config.getInternalToken();
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> chat(Map<String, Object> payload) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Internal-Token", internalToken);
        try {
            ResponseEntity<Map> response = rest.postForEntity(
                    baseUrl + "/internal/v1/chat",
                    new HttpEntity<>(payload, headers),
                    Map.class);
            Map<String, Object> body = response.getBody();
            if (body == null) {
                throw new AgentException(502, "LLM_UNAVAILABLE", "商家智能体返回空响应");
            }
            return body;
        } catch (HttpStatusCodeException e) {
            throw new AgentException(502, "LLM_UNAVAILABLE",
                    "商家智能体调用失败：" + e.getRawStatusCode());
        } catch (ResourceAccessException e) {
            throw new AgentException(502, "LLM_UNAVAILABLE", "商家智能体不可达或超时");
        }
    }
}
