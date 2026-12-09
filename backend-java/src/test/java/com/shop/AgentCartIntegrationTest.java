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
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 智能体阶段 2（购物车）集成测试：
 * 四端点 CRUD、估算价、幂等、错误对象，以及 Web 购物车映射 / 接手。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AgentCartIntegrationTest {

    private static final String AGENT_TOKEN = "acp-demo-token-2026";
    private static final String API_VERSION = "2026-11-19";

    @DynamicPropertySource
    static void dataDirProperties(DynamicPropertyRegistry registry) throws IOException {
        Path dataDir = Files.createTempDirectory("shop-agent-cart-test-");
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
                                        String bearer, String idempotencyKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("API-Version", API_VERSION);
        if (bearer != null) {
            headers.setBearerAuth(bearer);
        }
        if (idempotencyKey != null) {
            headers.set("Idempotency-Key", idempotencyKey);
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

    private String product(String token, String categoryId, String name, int price, int stock)
            throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("name", name);
        payload.put("price", price);
        payload.put("stock", stock);
        payload.put("description", name);
        payload.put("category_id", categoryId);
        ResponseEntity<String> response = call(HttpMethod.POST, "/api/seller/products", payload, token, null);
        assertEquals(200, response.getStatusCodeValue(), response.getBody());
        return body(response).path("product").path("id").asText();
    }

    private String customerId(String token) throws Exception {
        ResponseEntity<String> response = call(HttpMethod.GET, "/api/customer/me", null, token, null);
        assertEquals(200, response.getStatusCodeValue());
        JsonNode me = body(response);
        return me.has("customer") ? me.path("customer").path("id").asText() : me.path("id").asText();
    }

    @Test
    void agentCartEndpoints() throws Exception {
        // 1. 未携带智能体 token → 401 + 扁平错误对象
        ResponseEntity<String> anonymous = call(HttpMethod.POST, "/carts", emptyCartBody(), null, null);
        assertEquals(401, anonymous.getStatusCodeValue());
        assertEquals("UNAUTHORIZED", body(anonymous).path("code").asText());

        // 1.1 所有 POST 必带 Idempotency-Key
        ResponseEntity<String> missingKey = call(HttpMethod.POST, "/carts", emptyCartBody(), AGENT_TOKEN, null);
        assertEquals(400, missingKey.getStatusCodeValue());
        assertEquals("INVALID_PARAMS", body(missingKey).path("code").asText());
        assertEquals("Idempotency-Key", body(missingKey).path("param").asText());

        // 2. 准备商品与客户
        String seller = sellerToken();
        String top = category(seller, "数码", null);
        String leaf = category(seller, "耳机", top);
        String firstId = product(seller, leaf, "蓝牙耳机", 89, 5);
        String secondId = product(seller, leaf, "有线耳机", 12, 3);

        Map<String, Object> register = new LinkedHashMap<>();
        register.put("username", "agentbuyer");
        register.put("password", "Agent1234!");
        register.put("phone", "13800138000");
        register.put("trade_location", "北京市");
        ResponseEntity<String> registered = call(HttpMethod.POST, "/api/customer/register", register, null, null);
        assertEquals(200, registered.getStatusCodeValue(), registered.getBody());
        Map<String, Object> login = new LinkedHashMap<>();
        login.put("username", "agentbuyer");
        login.put("password", "Agent1234!");
        ResponseEntity<String> customerLogin = call(HttpMethod.POST, "/api/customer/login", login, null, null);
        assertEquals(200, customerLogin.getStatusCodeValue(), customerLogin.getBody());
        String customerToken = body(customerLogin).path("token").asText();
        String buyerId = customerId(customerToken);

        // 3. 创建购物车：2 件 × 8900 + 1 件 × 1200 = 19000
        Map<String, Object> create = new LinkedHashMap<>();
        create.put("buyer", buyer("agent@example.com", buyerId));
        create.put("line_items", Arrays.asList(line(firstId, 2), line(secondId, 1)));
        String idemKey = UUID.randomUUID().toString();
        ResponseEntity<String> created = call(HttpMethod.POST, "/carts", create, AGENT_TOKEN, idemKey);
        assertEquals(201, created.getStatusCodeValue(), created.getBody());
        JsonNode cart = body(created);
        String cartId = cart.path("id").asText();
        assertNotNull(cartId);
        assertEquals(19000, totalAmount(cart, "subtotal"));
        assertEquals(19000, totalAmount(cart, "total"));
        assertEquals(2, cart.path("line_items").size());
        JsonNode firstLine = cart.path("line_items").get(0);
        assertEquals(firstId, firstLine.path("item").path("id").asText());
        assertEquals("蓝牙耳机", firstLine.path("item").path("name").asText());
        assertEquals(8900, firstLine.path("item").path("unit_amount").asInt());
        assertEquals(2, firstLine.path("quantity").asInt());
        assertEquals(17800, firstLine.path("totals").get(0).path("amount").asInt());
        assertTrue(cart.path("expires_at").asText().endsWith("Z"));
        assertTrue(cart.path("continue_url").asText().startsWith("http"));
        assertTrue(cart.path("continue_url").asText().contains("/cart"));
        assertTrue(cart.path("web_cart").path("synced").asBoolean());
        assertEquals(buyerId, cart.path("web_cart").path("customer_id").asText());

        // 4. 映射生效：客户 Web 购物车出现相同明细
        ResponseEntity<String> webCart = call(HttpMethod.GET, "/api/customer/cart", null, customerToken, null);
        assertEquals(200, webCart.getStatusCodeValue());
        JsonNode webItems = body(webCart).path("items");
        assertEquals(2, webItems.size());
        boolean mirrored = false;
        for (JsonNode item : webItems) {
            if (firstId.equals(item.path("product_id").asText())) {
                mirrored = item.path("quantity").asInt() == 2;
            }
        }
        assertTrue(mirrored, "智能体加购应映射到客户 Web 购物车");

        // 5. 幂等：同一 key 重复创建返回同一购物车
        ResponseEntity<String> replayed = call(HttpMethod.POST, "/carts", create, AGENT_TOKEN, idemKey);
        assertEquals(201, replayed.getStatusCodeValue());
        assertEquals("true", replayed.getHeaders().getFirst("Idempotent-Replayed"));
        assertEquals(cartId, body(replayed).path("id").asText());

        // 6. 检索与全量替换（同步覆盖 Web 购物车）
        assertEquals(200, call(HttpMethod.GET, "/carts/" + cartId, null, AGENT_TOKEN, null)
                .getStatusCodeValue());
        Map<String, Object> replace = new LinkedHashMap<>();
        replace.put("line_items", Arrays.asList(line(firstId, 3)));
        ResponseEntity<String> replaced = call(HttpMethod.PUT, "/carts/" + cartId, replace, AGENT_TOKEN, null);
        assertEquals(200, replaced.getStatusCodeValue(), replaced.getBody());
        JsonNode replacedCart = body(replaced);
        assertEquals(1, replacedCart.path("line_items").size());
        assertEquals(3 * 8900, totalAmount(replacedCart, "total"));
        JsonNode replacedLine = replacedCart.path("line_items").get(0);
        assertEquals(firstId, replacedLine.path("item").path("id").asText());
        assertEquals(8900, replacedLine.path("item").path("unit_amount").asInt());
        assertEquals(3, replacedLine.path("quantity").asInt());
        assertEquals(3 * 8900, replacedLine.path("totals").get(0).path("amount").asInt());
        assertEquals(1, replacedCart.path("web_cart").path("item_count").asInt());
        assertEquals(1, body(call(HttpMethod.GET, "/api/customer/cart", null, customerToken, null))
                .path("items").size());

        // 7. 反向接手：从客户 Web 购物车导入
        Map<String, Object> importBody = new LinkedHashMap<>();
        importBody.put("buyer", buyer(null, buyerId));
        importBody.put("import_web_cart", true);
        ResponseEntity<String> imported = call(HttpMethod.POST, "/carts", importBody,
                AGENT_TOKEN, UUID.randomUUID().toString());
        assertEquals(201, imported.getStatusCodeValue(), imported.getBody());
        JsonNode importedCart = body(imported);
        assertEquals(1, importedCart.path("line_items").size());
        assertEquals(3, importedCart.path("line_items").get(0).path("quantity").asInt());
        assertTrue(importedCart.path("web_cart").path("imported").asBoolean());

        // 8. 商品不存在 → PRODUCT_NOT_FOUND
        Map<String, Object> missing = new LinkedHashMap<>();
        missing.put("line_items", Arrays.asList(line("no-such-product", 1)));
        ResponseEntity<String> missingResponse = call(HttpMethod.POST, "/carts", missing,
                AGENT_TOKEN, UUID.randomUUID().toString());
        assertEquals(404, missingResponse.getStatusCodeValue());
        assertEquals("PRODUCT_NOT_FOUND", body(missingResponse).path("code").asText());

        // 9. 取消返回取消前的最终状态；之后检索/更新该 id 返回 404；不影响客户 Web 购物车
        ResponseEntity<String> cancelled = call(HttpMethod.POST,
                "/carts/" + cartId + "/cancel", null, AGENT_TOKEN, UUID.randomUUID().toString());
        assertEquals(200, cancelled.getStatusCodeValue(), cancelled.getBody());
        JsonNode cancelledCart = body(cancelled);
        assertEquals(1, cancelledCart.path("line_items").size());
        assertEquals(3 * 8900, totalAmount(cancelledCart, "total"));

        ResponseEntity<String> afterCancel = call(HttpMethod.GET, "/carts/" + cartId,
                null, AGENT_TOKEN, null);
        assertEquals(404, afterCancel.getStatusCodeValue());
        assertEquals("CART_NOT_FOUND", body(afterCancel).path("code").asText());
        assertEquals(404, call(HttpMethod.PUT, "/carts/" + cartId, replace, AGENT_TOKEN, null)
                .getStatusCodeValue());
        assertEquals(1, body(call(HttpMethod.GET, "/api/customer/cart", null, customerToken, null))
                .path("items").size());

        // 10. 加购不占库存：商品可售库存仍为 5
        JsonNode detail = body(call(HttpMethod.GET, "/api/products/" + firstId, null, null, null));
        assertEquals(5, detail.path("product").path("stock").asInt());
    }

    private int totalAmount(JsonNode cart, String type) {
        for (JsonNode total : cart.path("totals")) {
            if (type.equals(total.path("type").asText())) {
                return total.path("amount").asInt();
            }
        }
        throw new AssertionError("购物车 totals 缺少 " + type);
    }

    private Map<String, Object> buyer(String email, String customerId) {
        Map<String, Object> buyer = new LinkedHashMap<>();
        buyer.put("email", email);
        buyer.put("customer_id", customerId);
        return buyer;
    }

    private Map<String, Object> line(String productId, int quantity) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("id", productId);
        line.put("quantity", quantity);
        return line;
    }

    private Map<String, Object> emptyCartBody() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("line_items", Arrays.asList(line("x", 1)));
        return body;
    }
}
