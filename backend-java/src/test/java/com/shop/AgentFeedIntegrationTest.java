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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 智能体阶段 1（商品 feed）集成测试：
 * 鉴权、分页与 size 上限、字段与 SKU 映射、结构化属性、图片、实时库存与在售过滤。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AgentFeedIntegrationTest {

    private static final String AGENT_TOKEN = "acp-demo-token-2026";
    private static final String API_VERSION = "2026-11-19";

    @DynamicPropertySource
    static void dataDirProperties(DynamicPropertyRegistry registry) throws IOException {
        Path dataDir = Files.createTempDirectory("shop-agent-feed-test-");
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

    private String category(String token, String name, String parentId) throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("name", name);
        if (parentId != null) {
            payload.put("parent_id", parentId);
        }
        ResponseEntity<String> response = call(HttpMethod.POST, "/api/seller/categories", payload, token, null);
        assertEquals(200, response.getStatusCodeValue(), response.getBody());
        return body(response).path("category").path("id").asText();
    }

    private String product(String token, String categoryId, String name, int price, int stock,
                           List<String> imageUrls, Map<String, Object> attributes,
                           boolean custom) throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("name", name);
        payload.put("price", price);
        payload.put("stock", stock);
        payload.put("description", name + "的描述");
        payload.put("category_id", categoryId);
        if (imageUrls != null) {
            payload.put("image_urls", imageUrls);
        }
        if (attributes != null) {
            payload.put("attributes", attributes);
        }
        if (custom) {
            payload.put("is_custom", true);
        }
        ResponseEntity<String> response = call(HttpMethod.POST, "/api/seller/products", payload, token, null);
        assertEquals(200, response.getStatusCodeValue(), response.getBody());
        return body(response).path("product").path("id").asText();
    }

    private JsonNode itemById(JsonNode feed, String productId) {
        for (JsonNode item : feed.path("products")) {
            if (productId.equals(item.path("id").asText())) {
                return item;
            }
        }
        return null;
    }

    @Test
    void agentProductFeed() throws Exception {
        // 1. 鉴权：无 token / 错误 token → 401；错误 API-Version → 400
        ResponseEntity<String> anonymous = call(HttpMethod.GET, "/api/agent/feed", null, null, null);
        assertEquals(401, anonymous.getStatusCodeValue());
        assertEquals("UNAUTHORIZED", body(anonymous).path("code").asText());

        ResponseEntity<String> wrongToken = call(HttpMethod.GET, "/api/agent/feed", null, "bad-token", null);
        assertEquals(401, wrongToken.getStatusCodeValue());

        ResponseEntity<String> wrongVersion = call(HttpMethod.GET, "/api/agent/feed", null, AGENT_TOKEN, "2020-01-01");
        assertEquals(400, wrongVersion.getStatusCodeValue());
        assertEquals("INVALID_PARAMS", body(wrongVersion).path("code").asText());

        // 2. size 上限 100 与参数校验
        assertEquals(400, call(HttpMethod.GET, "/api/agent/feed?size=101", null, AGENT_TOKEN, null)
                .getStatusCodeValue());
        assertEquals(400, call(HttpMethod.GET, "/api/agent/feed?size=abc", null, AGENT_TOKEN, null)
                .getStatusCodeValue());
        assertEquals(400, call(HttpMethod.GET, "/api/agent/feed?page=0", null, AGENT_TOKEN, null)
                .getStatusCodeValue());

        // 3. 准备二级类别与三个在售商品
        String seller = sellerToken();
        String top = category(seller, "数码", null);
        String leaf = category(seller, "耳机", top);

        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("颜色", Arrays.asList("黑", "白"));
        attributes.put("材质", "塑料");
        attributes.put("防水", true);

        String firstId = product(seller, leaf, "蓝牙耳机", 89, 5,
                Arrays.asList("/uploads/demo.jpg"), attributes, false);
        String secondId = product(seller, leaf, "有线耳机", 12, 3, null, null, false);
        String thirdId = product(seller, leaf, "头戴耳机", 199, 2, null, null, true);

        // 4. 分页：total 与 has_more 正确，两页合并无重复
        ResponseEntity<String> firstPage = call(HttpMethod.GET, "/api/agent/feed?page=1&size=2",
                null, AGENT_TOKEN, null);
        assertEquals(200, firstPage.getStatusCodeValue(), firstPage.getBody());
        assertEquals(API_VERSION, firstPage.getHeaders().getFirst("API-Version"));
        JsonNode pageOne = body(firstPage);
        assertEquals(3, pageOne.path("total").asInt());
        assertEquals(1, pageOne.path("page").asInt());
        assertEquals(2, pageOne.path("size").asInt());
        assertEquals(2, pageOne.path("products").size());

        JsonNode pageTwo = body(call(HttpMethod.GET, "/api/agent/feed?page=2&size=2",
                null, AGENT_TOKEN, null));
        assertEquals(1, pageTwo.path("products").size());

        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode item : pageOne.path("products")) {
            seen.add(item.path("id").asText());
        }
        for (JsonNode item : pageTwo.path("products")) {
            seen.add(item.path("id").asText());
        }
        assertEquals(3, seen.size());
        assertEquals(new LinkedHashSet<>(Arrays.asList(firstId, secondId, thirdId)), seen);

        // 5. 字段符合协议：id/sku/name/price(分)/stock/category/description/images/
        //    attributes/created_at/updated_at
        JsonNode full = body(call(HttpMethod.GET, "/api/agent/feed?page=1&size=100",
                null, AGENT_TOKEN, null));
        JsonNode first = itemById(full, firstId);
        assertNotNull(first, "feed 应包含已发布商品");
        assertEquals(firstId, first.path("id").asText());
        assertEquals(firstId, first.path("sku").asText(), "每个商品 = 一个 SKU");
        assertEquals("蓝牙耳机", first.path("name").asText());
        assertTrue(first.path("price").isInt());
        assertEquals(8900, first.path("price").asInt(), "89 元应为 8900 分");
        assertEquals(5, first.path("stock").asInt());
        assertEquals("蓝牙耳机的描述", first.path("description").asText());
        List<String> images = textList(first.path("images"));
        assertEquals(1, images.size());
        assertTrue(images.get(0).startsWith("http"), "feed 图片应为绝对 URL：" + images.get(0));
        assertTrue(images.get(0).endsWith("/uploads/demo.jpg"));
        assertEquals("耳机", first.path("category").asText(), "category 为类别名字符串");
        assertTrue(first.path("attributes").isObject());
        assertEquals(Arrays.asList("黑", "白"), textList(first.path("attributes").path("颜色")));
        assertEquals("塑料", first.path("attributes").path("材质").asText());
        assertTrue(first.path("attributes").path("防水").asBoolean());
        assertIsoUtc(first.path("created_at").asText());
        assertIsoUtc(first.path("updated_at").asText());

        // 未配置属性的商品返回空对象
        JsonNode second = itemById(full, secondId);
        assertNotNull(second);
        assertTrue(second.path("attributes").isObject());
        assertEquals(0, second.path("attributes").size());
        assertEquals(0, second.path("images").size());
        assertFalse(first.path("custom_order_only").asBoolean(), "普通商品不应标记为定制");

        // 定制商品：照常进 feed，但标注需回 Web 端下单
        JsonNode third = itemById(full, thirdId);
        assertNotNull(third);
        assertTrue(third.path("custom_order_only").asBoolean());
        assertTrue(third.path("description").asText().contains("需回 Web"));
        assertEquals("web", third.path("attributes").path("order_channel").asText());

        // 6. 数据真实性：调整库存后 feed 立即变化
        Map<String, Object> stockBody = new LinkedHashMap<>();
        stockBody.put("stock", 2);
        ResponseEntity<String> adjusted = call(HttpMethod.PATCH,
                "/api/seller/products/" + firstId + "/stock", stockBody, seller, null);
        assertEquals(200, adjusted.getStatusCodeValue(), adjusted.getBody());
        JsonNode afterAdjust = itemById(body(call(HttpMethod.GET, "/api/agent/feed?size=100",
                null, AGENT_TOKEN, null)), firstId);
        assertEquals(2, afterAdjust.path("stock").asInt(), "feed 库存应与商城实时一致");

        // 7. 仅返回在售商品：下架后不再出现
        ResponseEntity<String> offShelf = call(HttpMethod.POST,
                "/api/seller/products/" + thirdId + "/off-shelf", null, seller, null);
        assertEquals(200, offShelf.getStatusCodeValue(), offShelf.getBody());
        JsonNode afterOffShelf = body(call(HttpMethod.GET, "/api/agent/feed?size=100",
                null, AGENT_TOKEN, null));
        assertEquals(2, afterOffShelf.path("total").asInt());
        assertNull(itemById(afterOffShelf, thirdId));

        // 8. 默认 size=50（协议约定）
        JsonNode defaultPage = body(call(HttpMethod.GET, "/api/agent/feed", null, AGENT_TOKEN, null));
        assertEquals(50, defaultPage.path("size").asInt());
        assertEquals(2, defaultPage.path("products").size());

        // 9. 发现文档结构对齐协议：protocol / transports / capabilities.services / endpoints
        JsonNode discovery = body(call(HttpMethod.GET, "/.well-known/acp.json", null, null, null));
        assertEquals("acp", discovery.path("protocol").path("name").asText());
        assertEquals(API_VERSION,
                discovery.path("protocol").path("supported_versions").get(0).asText());
        assertEquals("rest", discovery.path("transports").get(0).asText());
        Set<String> services = new LinkedHashSet<>();
        for (JsonNode service : discovery.path("capabilities").path("services")) {
            services.add(service.asText());
        }
        assertTrue(services.contains("product_feed"));
        assertTrue(services.contains("carts"));
        assertTrue(discovery.path("endpoints").path("product_feed").asText()
                .endsWith("/api/agent/feed"));
        assertTrue(discovery.path("endpoints").path("carts").asText().endsWith("/carts"));
    }

    private List<String> textList(JsonNode array) {
        List<String> values = new ArrayList<>();
        for (JsonNode element : array) {
            values.add(element.asText());
        }
        return values;
    }

    private void assertIsoUtc(String value) {
        assertNotNull(value);
        assertTrue(value.endsWith("Z"), "时间应为 ISO 8601 UTC：" + value);
        assertTrue(value.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z"),
                "时间格式不正确：" + value);
    }
}
