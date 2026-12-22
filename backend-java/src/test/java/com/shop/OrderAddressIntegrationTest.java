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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 智能体订单补填/修改收货地址（PATCH /api/customer/orders/{id}/address）集成测试。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrderAddressIntegrationTest {

    @DynamicPropertySource
    static void dataDirProperties(DynamicPropertyRegistry registry) throws IOException {
        Path dataDir = Files.createTempDirectory("shop-order-address-test-");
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

    private String createAddress(String token, String receiver) throws Exception {
        ResponseEntity<String> created = call(HttpMethod.POST, "/api/customer/addresses",
                map("receiver_name", receiver, "receiver_phone", "13800001111",
                        "province", "浙江省", "city", "杭州市", "district", "西湖区",
                        "detail", "文三路 100 号", "postal_code", "310000", "is_default", true), token);
        assertEquals(200, created.getStatusCodeValue(), created.getBody());
        return body(created).path("address").path("id").asText();
    }

    @Test
    void fillAndUpdateOrderAddress() throws Exception {
        JsonNode user = registerAndLogin("addr_user", "13900004444");
        String token = user.path("token").asText();
        String customerId = user.path("customer").path("id").asText();
        String addressId = createAddress(token, "张三");

        // 模拟智能体 complete 生成的无收货地址订单
        String orderId = "ord_agent_no_addr";
        String now = Utils.nowIso();
        db.transaction(conn -> {
            Jdbc.update(conn,
                    "INSERT INTO shop_order (id, order_no, customer_id, status, total_cents, created_at, updated_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                    orderId, "NO-AGENT-0001", customerId, "PENDING_PAYMENT", 1990, now, now);
            return null;
        });

        // 补填地址
        ResponseEntity<String> updated = call(HttpMethod.PATCH,
                "/api/customer/orders/" + orderId + "/address", map("address_id", addressId), token);
        assertEquals(200, updated.getStatusCodeValue(), updated.getBody());
        JsonNode order = body(updated).path("order");
        assertEquals("张三", order.path("address").path("receiver_name").asText());
        assertEquals("浙江省杭州市西湖区", order.path("address").path("region").asText());
        assertEquals("文三路 100 号", order.path("address").path("detail").asText());

        // 订单详情持久化生效
        ResponseEntity<String> detail = call(HttpMethod.GET, "/api/customer/orders/" + orderId, null, token);
        assertEquals(200, detail.getStatusCodeValue(), detail.getBody());
        assertEquals("张三", body(detail).path("order").path("address").path("receiver_name").asText());

        // 已发货后不可再修改
        db.transaction(conn -> {
            Jdbc.update(conn, "UPDATE shop_order SET status = 'SHIPPING' WHERE id = ?", orderId);
            return null;
        });
        assertEquals(409, call(HttpMethod.PATCH,
                "/api/customer/orders/" + orderId + "/address", map("address_id", addressId), token)
                .getStatusCodeValue());

        // 其他客户不能操作该订单
        JsonNode other = registerAndLogin("addr_other", "13900005555");
        String otherToken = other.path("token").asText();
        String otherAddressId = createAddress(otherToken, "李四");
        assertEquals(404, call(HttpMethod.PATCH,
                "/api/customer/orders/" + orderId + "/address",
                map("address_id", otherAddressId), otherToken).getStatusCodeValue());

        // 缺少 address_id 参数校验
        ResponseEntity<String> invalid = call(HttpMethod.PATCH,
                "/api/customer/orders/" + orderId + "/address", map(), token);
        assertEquals(422, invalid.getStatusCodeValue());
        assertTrue(body(invalid).path("error").path("message").asText().length() > 0);
    }
}
