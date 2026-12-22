package com.shop;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shop.db.Db;
import com.shop.db.Jdbc;
import com.shop.services.OrderService;
import com.shop.util.Utils;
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
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 订单列表/详情 Web 适配（R-06 / FR-037）：
 * 24 小时支付超时自动取消状态、智能体订单交易完成后复用既有售后流程。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrderListAdaptationIntegrationTest {

    @DynamicPropertySource
    static void dataDirProperties(DynamicPropertyRegistry registry) throws IOException {
        Path dataDir = Files.createTempDirectory("shop-order-list-test-");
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

    @Autowired
    private Db db;

    @Autowired
    private OrderService orderService;

    private ResponseEntity<String> call(HttpMethod method, String path, Object body, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        try {
            String payload = body == null ? null : json.writeValueAsString(body);
            return rest.exchange("http://127.0.0.1:" + port + path, method,
                    new HttpEntity<>(payload, headers), String.class);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode body(ResponseEntity<String> response) throws Exception {
        String raw = response.getBody();
        return json.readTree(raw == null || raw.isEmpty() ? "{}" : raw);
    }

    private Map<String, Object> map(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            result.put((String) pairs[i], pairs[i + 1]);
        }
        return result;
    }

    private JsonNode registerAndLogin(String username, String phone) throws Exception {
        ResponseEntity<String> reg = call(HttpMethod.POST, "/api/customer/register",
                map("username", username, "password", "Pass1234!", "phone", phone,
                        "trade_location", "一号门"), null);
        assertEquals(200, reg.getStatusCodeValue(), reg.getBody());
        ResponseEntity<String> login = call(HttpMethod.POST, "/api/customer/login",
                map("username", username, "password", "Pass1234!"), null);
        assertEquals(200, login.getStatusCodeValue(), login.getBody());
        return body(login);
    }

    private void insertOrder(String orderId, String orderNo, String customerId, String status,
                             String createdAt) {
        db.transaction(conn -> {
            Jdbc.update(conn,
                    "INSERT INTO shop_order (id, order_no, customer_id, status, total_cents, "
                            + "direct_deducted, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    orderId, orderNo, customerId, status, 1990, 1, createdAt, createdAt);
            return null;
        });
    }

    private void insertProduct(String productId) {
        String now = Utils.nowIso();
        db.transaction(conn -> {
            Jdbc.update(conn,
                    "INSERT OR IGNORE INTO seller (id, username, password_hash, created_at) "
                            + "VALUES (?, ?, ?, ?)",
                    "seller_test", "seller_test", "placeholder", now);
            Jdbc.update(conn,
                    "INSERT OR IGNORE INTO category (id, name, level, created_at) VALUES (?, ?, ?, ?)",
                    "cat_test", "测试分类", 1, now);
            Jdbc.update(conn,
                    "INSERT INTO product (id, seller_id, category_id, name, description, price_cents, "
                            + "stock, status, published_at, created_at, updated_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    productId, "seller_test", "cat_test", "智能体下单商品", "", 1990, 10,
                    "ON_SALE", now, now, now);
            return null;
        });
    }

    private void insertOrderItem(String itemId, String orderId) {
        insertProduct("prod_" + itemId);
        db.transaction(conn -> {
            Jdbc.update(conn,
                    "INSERT INTO order_item (id, order_id, product_id, product_name, price_cents, "
                            + "quantity, subtotal_cents) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    itemId, orderId, "prod_" + itemId, "智能体下单商品", 1990, 1, 1990);
            return null;
        });
    }

    @Test
    void timeoutCancelledOrderShowsInListAndDetail() throws Exception {
        JsonNode user = registerAndLogin("timeout_user", "13900006666");
        String token = user.path("token").asText();
        String customerId = user.path("customer").path("id").asText();

        String orderId = "ord_timeout_case";
        String itemId = "oi_timeout_case";
        String createdAt = Utils.toIso(Utils.now().minusHours(25));
        insertOrder(orderId, "TIMEOUT-0001", customerId, "PENDING_PAYMENT", createdAt);
        insertOrderItem(itemId, orderId);

        assertTrue(orderService.expirePendingOrders() >= 1);

        ResponseEntity<String> detail = call(HttpMethod.GET, "/api/customer/orders/" + orderId,
                null, token);
        assertEquals(200, detail.getStatusCodeValue(), detail.getBody());
        JsonNode order = body(detail).path("order");
        assertEquals("CANCELLED", order.path("status").asText());
        assertEquals("已取消", order.path("status_label").asText());
        assertTrue(order.path("cancelled_by_timeout").asBoolean());
        assertEquals("SYSTEM", order.path("cancel_by").asText());
        assertTrue(order.path("cancel_reason").asText().contains("24"));
        assertTrue(order.path("cancelled_at").asText().length() > 0);
        assertFalse(order.path("can_pay").asBoolean());
        assertFalse(order.path("can_cancel").asBoolean());
        assertFalse(order.path("can_after_sale").asBoolean());

        // 列表（已取消筛选）与详情字段一致，前端可直接展示「支付超时自动取消」
        ResponseEntity<String> list = call(HttpMethod.GET,
                "/api/customer/orders?status=CANCELLED", null, token);
        assertEquals(200, list.getStatusCodeValue(), list.getBody());
        JsonNode found = null;
        for (JsonNode item : body(list).path("items")) {
            if (orderId.equals(item.path("id").asText())) {
                found = item;
            }
        }
        assertNotNull(found);
        assertEquals("已取消", found.path("status_label").asText());
        assertTrue(found.path("cancelled_by_timeout").asBoolean());
        assertTrue(found.path("cancelled_at").asText().length() > 0);

        // 客户主动取消不应被误标为支付超时
        String manualId = "ord_manual_cancel";
        insertOrder(manualId, "MANUAL-0001", customerId, "PENDING_PAYMENT", Utils.nowIso());
        insertOrderItem("oi_manual_cancel", manualId);
        ResponseEntity<String> cancelled = call(HttpMethod.POST,
                "/api/customer/orders/" + manualId + "/cancel", null, token);
        assertEquals(200, cancelled.getStatusCodeValue(), cancelled.getBody());
        JsonNode manual = body(call(HttpMethod.GET, "/api/customer/orders/" + manualId,
                null, token)).path("order");
        assertEquals("CANCELLED", manual.path("status").asText());
        assertEquals("CUSTOMER", manual.path("cancel_by").asText());
        assertFalse(manual.path("cancelled_by_timeout").asBoolean());
    }

    @Test
    void completedAgentOrderCanApplyAfterSaleFromWeb() throws Exception {
        JsonNode user = registerAndLogin("aftersale_user", "13900007777");
        String token = user.path("token").asText();
        String customerId = user.path("customer").path("id").asText();

        // 模拟智能体 complete 生成的订单：直扣库存、无收货地址，履约后交易完成
        String orderId = "ord_agent_aftersale";
        String itemId = "oi_agent_aftersale";
        insertOrder(orderId, "AGENT-0001", customerId, "COMPLETED", Utils.nowIso());
        insertOrderItem(itemId, orderId);

        ResponseEntity<String> detail = call(HttpMethod.GET, "/api/customer/orders/" + orderId,
                null, token);
        assertEquals(200, detail.getStatusCodeValue(), detail.getBody());
        JsonNode order = body(detail).path("order");
        assertEquals("COMPLETED", order.path("status").asText());
        assertEquals("交易完成", order.path("status_label").asText());
        assertTrue(order.path("can_after_sale").asBoolean());
        assertEquals(0, order.path("after_sale_count").asInt());
        assertEquals(itemId, order.path("items").get(0).path("id").asText());

        // 复用既有售后接口申请（FR-037：售后走 Web，不新增协议端点）
        ResponseEntity<String> applied = call(HttpMethod.POST, "/api/customer/after-sales",
                map("order_item_id", itemId, "title", "智能体订单售后",
                        "description", "商品与描述不符",
                        "image_urls", Collections.emptyList()), token);
        assertEquals(200, applied.getStatusCodeValue(), applied.getBody());
        JsonNode afterSale = body(applied).path("after_sale");
        assertEquals("PENDING", afterSale.path("status").asText());
        assertEquals(orderId, afterSale.path("order_id").asText());
        assertEquals(itemId, afterSale.path("order_item_id").asText());

        // 订单详情按订单项回填售后，售后列表可查到该申请
        JsonNode refreshed = body(call(HttpMethod.GET,
                "/api/customer/orders/" + orderId, null, token)).path("order");
        assertEquals(1, refreshed.path("after_sale_count").asInt());
        assertEquals(afterSale.path("id").asText(),
                refreshed.path("aftersales").get(0).path("id").asText());
        assertEquals(itemId, refreshed.path("aftersales").get(0)
                .path("order_item_id").asText());

        JsonNode afterSales = body(call(HttpMethod.GET, "/api/customer/after-sales",
                null, token));
        assertEquals(1, afterSales.path("total").asInt());
        assertEquals("PENDING", afterSales.path("items").get(0).path("status").asText());
        assertEquals(orderId, afterSales.path("items").get(0).path("order_id").asText());
    }
}
