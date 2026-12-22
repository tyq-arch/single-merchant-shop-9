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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 定制商品引导（FR-036）集成测试：
 * 定制标记写入结构化属性后，公开详情返回 is_custom/attributes，feed 原样输出供智能体引导回 Web 端下单。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CustomProductGuideIntegrationTest {

    private static final String AGENT_TOKEN = "acp-demo-token-2026";
    private static final String API_VERSION = "2026-11-19";

    @DynamicPropertySource
    static void dataDirProperties(DynamicPropertyRegistry registry) throws IOException {
        Path dataDir = Files.createTempDirectory("shop-custom-guide-test-");
        registry.add("SHOP_DATA_DIR", dataDir::toString);
        registry.add("SHOP_DB_PATH", () -> dataDir.resolve("shop.db").toString());
        registry.add("SHOP_UPLOAD_DIR", () -> dataDir.resolve("uploads").toString());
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

    private ResponseEntity<String> call(HttpMethod method, String path, Object body,
                                        String bearer, String apiVersion) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("API-Version", apiVersion == null ? API_VERSION : apiVersion);
        if (bearer != null) {
            headers.setBearerAuth(bearer);
        }
        try {
            String payload = body == null ? null : json.writeValueAsString(body);
            return rest.exchange(url(path), method, new HttpEntity<>(payload, headers), String.class);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode body(ResponseEntity<String> response) throws Exception {
        String raw = response.getBody();
        return json.readTree(raw == null || raw.isEmpty() ? "{}" : raw);
    }

    private String sellerToken() throws Exception {
        Map<String, Object> login = new LinkedHashMap<>();
        login.put("username", "seller");
        login.put("password", "seller123");
        ResponseEntity<String> response = call(HttpMethod.POST, "/api/seller/login", login, null, null);
        assertEquals(200, response.getStatusCodeValue());
        return body(response).path("token").asText();
    }

    private String leafCategory(String token) throws Exception {
        // 同一测试类共用 DB，类别名加时间戳避开「同级同名」冲突
        String suffix = String.valueOf(System.nanoTime());
        Map<String, Object> top = new LinkedHashMap<>();
        top.put("name", "礼品定制-" + suffix);
        ResponseEntity<String> topResponse = call(HttpMethod.POST, "/api/seller/categories", top, token, null);
        assertEquals(200, topResponse.getStatusCodeValue(), topResponse.getBody());
        String topId = body(topResponse).path("category").path("id").asText();

        Map<String, Object> leaf = new LinkedHashMap<>();
        leaf.put("name", "定制水杯-" + suffix);
        leaf.put("parent_id", topId);
        ResponseEntity<String> leafResponse = call(HttpMethod.POST, "/api/seller/categories", leaf, token, null);
        assertEquals(200, leafResponse.getStatusCodeValue(), leafResponse.getBody());
        return body(leafResponse).path("category").path("id").asText();
    }

    private String publishProduct(String token, String categoryId, String name, String description,
                                  Map<String, Object> attributes) throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("name", name);
        payload.put("price", 129);
        payload.put("stock", 5);
        payload.put("description", description);
        payload.put("category_id", categoryId);
        if (attributes != null) {
            payload.put("attributes", attributes);
        }
        ResponseEntity<String> response = call(HttpMethod.POST, "/api/seller/products", payload, token, null);
        assertEquals(200, response.getStatusCodeValue(), response.getBody());
        return body(response).path("product").path("id").asText();
    }

    private JsonNode feedItem(String productId) throws Exception {
        ResponseEntity<String> response = call(HttpMethod.GET, "/api/agent/feed?page=1&size=100",
                null, AGENT_TOKEN, null);
        assertEquals(200, response.getStatusCodeValue(), response.getBody());
        for (JsonNode item : body(response).path("products")) {
            if (productId.equals(item.path("id").asText())) {
                return item;
            }
        }
        return null;
    }

    @Test
    void customMarkerFlowsToPublicDetailAndAgentFeed() throws Exception {
        String token = sellerToken();
        String categoryId = leafCategory(token);

        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("定制商品", true);
        attributes.put("下单方式", "需回 Web 端下单");
        attributes.put("颜色", "白色");
        String customId = publishProduct(token, categoryId, "定制刻字保温杯", "支持杯身刻字与配色定制",
                attributes);

        // 1. 公开详情：返回结构化属性并由后端计算 is_custom
        ResponseEntity<String> detail = call(HttpMethod.GET, "/api/products/" + customId, null, null, null);
        assertEquals(200, detail.getStatusCodeValue(), detail.getBody());
        JsonNode product = body(detail).path("product");
        assertTrue(product.path("is_custom").asBoolean(), "定制商品详情应标记 is_custom=true");
        assertTrue(product.path("attributes").isObject());
        assertTrue(product.path("attributes").path("定制商品").asBoolean());
        assertEquals("需回 Web 端下单", product.path("attributes").path("下单方式").asText());
        assertEquals("白色", product.path("attributes").path("颜色").asText());

        // 2. 智能体 feed：原样输出定制标记，供智能体引导回 Web 端下单
        JsonNode feedItem = feedItem(customId);
        assertNotNull(feedItem, "定制商品应照常进入 feed");
        assertTrue(feedItem.path("attributes").path("定制商品").asBoolean());
        assertEquals("需回 Web 端下单", feedItem.path("attributes").path("下单方式").asText());
        assertTrue(feedItem.path("attributes").path("下单方式").asText().contains("需回 Web 端下单"));

        // 3. 普通商品：不带定制标记，详情与 feed 均不误判
        String normalId = publishProduct(token, categoryId, "普通保温杯", "普通商品描述", null);
        ResponseEntity<String> normalDetail = call(HttpMethod.GET, "/api/products/" + normalId, null, null, null);
        JsonNode normalProduct = body(normalDetail).path("product");
        assertFalse(normalProduct.path("is_custom").asBoolean());
        assertTrue(normalProduct.path("attributes").isObject());
        assertEquals(0, normalProduct.path("attributes").size());
        JsonNode normalFeedItem = feedItem(normalId);
        assertNotNull(normalFeedItem);
        assertEquals(0, normalFeedItem.path("attributes").size());
    }

    @Test
    void descriptionMarkerAlsoCountsAsCustom() throws Exception {
        String token = sellerToken();
        String categoryId = leafCategory(token);

        // 旧商品/仅描述标注：没有结构化属性，但描述中写明了「需回 Web 端下单」
        String legacyId = publishProduct(token, categoryId, "手绘马克杯",
                "图案可自由定制，需回 Web 端下单", null);

        ResponseEntity<String> detail = call(HttpMethod.GET, "/api/products/" + legacyId, null, null, null);
        assertEquals(200, detail.getStatusCodeValue(), detail.getBody());
        assertTrue(body(detail).path("product").path("is_custom").asBoolean(),
                "描述含「需回 Web 端下单」也应识别为定制商品");

        JsonNode feedItem = feedItem(legacyId);
        assertNotNull(feedItem);
        assertTrue(feedItem.path("description").asText().contains("需回 Web 端下单"));
    }

    @Test
    void stringCustomFlagIsAccepted() throws Exception {
        String token = sellerToken();
        String categoryId = leafCategory(token);

        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("定制商品", "是");
        String customId = publishProduct(token, categoryId, "定制帆布包", "可印图案", attributes);

        ResponseEntity<String> detail = call(HttpMethod.GET, "/api/products/" + customId, null, null, null);
        assertEquals(200, detail.getStatusCodeValue(), detail.getBody());
        JsonNode product = body(detail).path("product");
        assertTrue(product.path("is_custom").asBoolean());
        assertEquals(Arrays.asList("是"), Arrays.asList(product.path("attributes").path("定制商品").asText()));
    }
}
