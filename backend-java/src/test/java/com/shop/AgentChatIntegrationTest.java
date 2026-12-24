package com.shop;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 智能体阶段 4（商家智能体）框架测试：
 * 发现文档、鉴权、Idempotency-Key、入参校验，以及模型未接入时的降级返回。
 * 真实模型与 RAG 由后续负责人接入，本测试不依赖外部网络。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AgentChatIntegrationTest {

    private static final String AGENT_TOKEN = "acp-demo-token-2026";
    private static final String API_VERSION = "2026-11-19";

    @DynamicPropertySource
    static void dataDirProperties(DynamicPropertyRegistry registry) throws IOException {
        Path dataDir = Files.createTempDirectory("shop-agent-chat-test-");
        registry.add("SHOP_DATA_DIR", dataDir::toString);
        registry.add("SHOP_DB_PATH", () -> dataDir.resolve("shop.db").toString());
        registry.add("SHOP_UPLOAD_DIR", () -> dataDir.resolve("uploads").toString());
        // 测试不依赖本地 TS 智能体服务：指向不可达端口，验证降级错误结构
        registry.add("SHOP_AGENT_SERVICE_URL", () -> "http://127.0.0.1:1");
    }

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private ObjectMapper json;

    private String url(String path) {
        return "http://127.0.0.1:" + port + path;
    }

    private ResponseEntity<String> chat(Object body, String bearer, String idempotencyKey,
                                        boolean withVersion) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (withVersion) {
            headers.set("API-Version", API_VERSION);
        }
        if (bearer != null) {
            headers.setBearerAuth(bearer);
        }
        if (idempotencyKey != null) {
            headers.set("Idempotency-Key", idempotencyKey);
        }
        return rest.exchange(url("/api/agent/chat"), HttpMethod.POST,
                new HttpEntity<>(body, headers), String.class);
    }

    private Map<String, Object> request(String question) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("session_id", "s-" + UUID.randomUUID());
        if (question != null) {
            body.put("question", question);
        }
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("product_id", "P-1001");
        body.put("context", context);
        return body;
    }

    private JsonNode bodyOf(ResponseEntity<String> response) throws Exception {
        return json.readTree(response.getBody());
    }

    @Test
    void discoveryDeclaresChat() throws Exception {
        ResponseEntity<String> response = rest.getForEntity(url("/.well-known/acp.json"), String.class);
        assertEquals(200, response.getStatusCodeValue());
        JsonNode doc = bodyOf(response);
        assertTrue(doc.path("capabilities").path("services").toString().contains("chat"));
        assertTrue(doc.path("endpoints").path("chat").asText().endsWith("/api/agent/chat"));
    }

    @Test
    void chatRequiresToken() throws Exception {
        ResponseEntity<String> response = chat(request("支持定制吗"), null,
                UUID.randomUUID().toString(), true);
        assertEquals(401, response.getStatusCodeValue());
        assertEquals("UNAUTHORIZED", bodyOf(response).path("code").asText());
    }

    @Test
    void chatRequiresApiVersion() throws Exception {
        ResponseEntity<String> response = chat(request("支持定制吗"), AGENT_TOKEN,
                UUID.randomUUID().toString(), false);
        assertEquals(400, response.getStatusCodeValue());
        assertEquals("INVALID_PARAMS", bodyOf(response).path("code").asText());
    }

    @Test
    void chatWithoutIdempotencyKeyReachesAgentService() throws Exception {
        // 平台测试连接探测 chat 不一定带 Idempotency-Key；应进入业务处理并返回下游降级结果
        ResponseEntity<String> response = chat(request("支持定制吗"), AGENT_TOKEN, null, true);
        assertEquals(502, response.getStatusCodeValue());
        assertEquals("LLM_UNAVAILABLE", bodyOf(response).path("code").asText());
    }

    @Test
    void platformProbePayloadWithoutIdempotencyKeyIsNotRejectedAsInvalidParams() throws Exception {
        // 复刻平台“测试连接”的真实探测请求：session_id=test、product_id 为空串、不带 Idempotency-Key
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("session_id", "test");
        body.put("question", "你好");
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("product_id", "");
        body.put("context", context);

        ResponseEntity<String> response = chat(body, AGENT_TOKEN, null, true);

        // 不应在参数校验阶段返回 400；进入下游后因测试环境 TS 不可达而降级为 502
        assertEquals(502, response.getStatusCodeValue());
        assertEquals("LLM_UNAVAILABLE", bodyOf(response).path("code").asText());
    }

    @Test
    void chatRejectsMissingQuestion() throws Exception {
        ResponseEntity<String> response = chat(request(null), AGENT_TOKEN,
                UUID.randomUUID().toString(), true);
        assertEquals(400, response.getStatusCodeValue());
        assertEquals("question", bodyOf(response).path("param").asText());
    }

    @Test
    void chatFallsBackWhenAgentServiceUnavailable() throws Exception {
        ResponseEntity<String> response = chat(request("这款耳机支持定制颜色吗"), AGENT_TOKEN,
                UUID.randomUUID().toString(), true);
        assertEquals(502, response.getStatusCodeValue());
        JsonNode error = bodyOf(response);
        assertEquals("LLM_UNAVAILABLE", error.path("code").asText());
        assertEquals("processing_error", error.path("type").asText());
    }
}

