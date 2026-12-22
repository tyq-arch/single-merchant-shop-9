package com.shop;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shop.db.Db;
import com.shop.db.Jdbc;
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
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 卖家发货前收货地址校验（FR-029 / R-05）：
 * 无地址或地址不完整时禁止发货（API 409、订单保持备货完成、不生成物流），补全后允许发货。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SellerShipAddressIntegrationTest {

    @DynamicPropertySource
    static void dataDirProperties(DynamicPropertyRegistry registry) throws IOException {
        Path dataDir = Files.createTempDirectory("shop-seller-ship-test-");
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

    private String registerCustomer(String username, String phone) throws Exception {
        ResponseEntity<String> reg = call(HttpMethod.POST, "/api/customer/register",
                map("username", username, "password", "Pass1234!", "phone", phone,
                        "trade_location", "一号门"), null);
        assertEquals(200, reg.getStatusCodeValue(), reg.getBody());
        return body(reg).path("customer").path("id").asText();
    }

    private String loginSeller() throws Exception {
        ResponseEntity<String> login = call(HttpMethod.POST, "/api/seller/login",
                map("username", "seller", "password", "seller123"), null);
        assertEquals(200, login.getStatusCodeValue(), login.getBody());
        return body(login).path("token").asText();
    }

    private void insertStockReadyOrder(String orderId, String orderNo, String customerId) {
        String now = Utils.nowIso();
        db.transaction(conn -> {
            Jdbc.update(conn,
                    "INSERT INTO shop_order (id, order_no, customer_id, status, total_cents, "
                            + "created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    orderId, orderNo, customerId, "STOCK_READY", 1990, now, now);
            return null;
        });
    }

    private void updateAddress(String orderId, String receiver, String phone,
                               String province, String city, String district, String detail) {
        db.transaction(conn -> {
            Jdbc.update(conn,
                    "UPDATE shop_order SET receiver_name = ?, receiver_phone = ?, receiver_province = ?, "
                            + "receiver_city = ?, receiver_district = ?, receiver_detail = ? WHERE id = ?",
                    receiver, phone, province, city, district, detail, orderId);
            return null;
        });
    }

    @Test
    void blockShippingWithoutValidAddressUntilCustomerFillsIt() throws Exception {
        String sellerToken = loginSeller();
        String customerId = registerCustomer("ship_user", "13900008888");
        String orderId = "ord_ship_no_addr";
        insertStockReadyOrder(orderId, "SHIP-0001", customerId);

        // 1. 智能体订单未带地址：无地址时不可发货
        JsonNode detail = body(call(HttpMethod.GET, "/api/seller/orders/" + orderId,
                null, sellerToken)).path("order");
        assertEquals("STOCK_READY", detail.path("status").asText());
        assertFalse(detail.path("has_shipping_address").asBoolean());

        ResponseEntity<String> blocked = call(HttpMethod.POST,
                "/api/seller/orders/" + orderId + "/ship",
                map("carrier", "SF", "tracking_no", "SF1234567890"), sellerToken);
        assertEquals(409, blocked.getStatusCodeValue(), blocked.getBody());
        assertTrue(body(blocked).path("error").path("message").asText().contains("收货地址"));

        // 订单仍停留在备货完成，未生成物流
        JsonNode still = body(call(HttpMethod.GET, "/api/seller/orders/" + orderId,
                null, sellerToken)).path("order");
        assertEquals("STOCK_READY", still.path("status").asText());
        assertEquals("NOT_SHIPPED", still.path("shipment_status").asText());

        // 2. 只有收货人和电话、缺少地址：仍视为无效地址
        updateAddress(orderId, "张三", "13800001111", null, null, null, null);
        JsonNode partial = body(call(HttpMethod.GET, "/api/seller/orders/" + orderId,
                null, sellerToken)).path("order");
        assertFalse(partial.path("has_shipping_address").asBoolean());
        ResponseEntity<String> partialBlocked = call(HttpMethod.POST,
                "/api/seller/orders/" + orderId + "/ship",
                map("carrier", "SF", "tracking_no", "SF1234567890"), sellerToken);
        assertEquals(409, partialBlocked.getStatusCodeValue(), partialBlocked.getBody());

        // 3. 客户补填详细地址（智能体订单形态：只有完整地址字符串、无省市区）后可发货
        updateAddress(orderId, "张三", "13800001111", null, null, null, "上海市浦东新区世纪大道 1 号");
        JsonNode filled = body(call(HttpMethod.GET, "/api/seller/orders/" + orderId,
                null, sellerToken)).path("order");
        assertTrue(filled.path("has_shipping_address").asBoolean());

        ResponseEntity<String> shipped = call(HttpMethod.POST,
                "/api/seller/orders/" + orderId + "/ship",
                map("carrier", "SF", "tracking_no", "SF1234567890"), sellerToken);
        assertEquals(200, shipped.getStatusCodeValue(), shipped.getBody());
        JsonNode shippedOrder = body(shipped).path("order");
        assertEquals("SHIPPING", shippedOrder.path("status").asText());
        assertTrue(shippedOrder.path("has_shipping_address").asBoolean());
        assertEquals("SF1234567890", body(shipped).path("shipment").path("tracking_no").asText());
    }
}
