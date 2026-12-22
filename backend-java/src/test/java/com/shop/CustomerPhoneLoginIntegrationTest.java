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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 手机号 + 验证码登录（FR-034 / FR-035）与自动建号补设密码集成测试。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CustomerPhoneLoginIntegrationTest {

    @DynamicPropertySource
    static void dataDirProperties(DynamicPropertyRegistry registry) throws IOException {
        Path dataDir = Files.createTempDirectory("shop-phone-login-test-");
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

    private String smsCode(String phone) throws Exception {
        ResponseEntity<String> sent = call(HttpMethod.POST, "/api/customer/sms-code",
                map("phone", phone), null);
        assertEquals(200, sent.getStatusCodeValue(), sent.getBody());
        return body(sent).path("code").asText();
    }

    @Test
    void autoRegisterViaSmsThenSetPassword() throws Exception {
        String phone = "13900001111";

        // 错误验证码拒绝
        smsCode(phone);
        assertEquals(401, call(HttpMethod.POST, "/api/customer/phone-login",
                map("phone", phone, "code", "000000"), null).getStatusCodeValue());

        // 正确验证码：自动建号并登录
        String code = smsCode(phone);
        ResponseEntity<String> login = call(HttpMethod.POST, "/api/customer/phone-login",
                map("phone", phone, "code", code), null);
        assertEquals(200, login.getStatusCodeValue(), login.getBody());
        JsonNode loginBody = body(login);
        String token = loginBody.path("token").asText();
        assertFalse(token.isEmpty());
        assertTrue(loginBody.path("is_new").asBoolean());
        assertEquals(phone, loginBody.path("customer").path("username").asText());
        assertFalse(loginBody.path("customer").path("has_password").asBoolean());

        // 验证码一次性：重复使用失败
        assertEquals(401, call(HttpMethod.POST, "/api/customer/phone-login",
                map("phone", phone, "code", code), null).getStatusCodeValue());

        // 补设密码：弱密码拒绝，合规密码成功
        assertEquals(422, call(HttpMethod.POST, "/api/customer/password/set",
                map("new_password", "abcdefgh"), token).getStatusCodeValue());
        ResponseEntity<String> set = call(HttpMethod.POST, "/api/customer/password/set",
                map("new_password", "Phone123!"), token);
        assertEquals(200, set.getStatusCodeValue(), set.getBody());
        assertTrue(body(set).path("customer").path("has_password").asBoolean());

        // 已设置后不可重复设置
        assertEquals(409, call(HttpMethod.POST, "/api/customer/password/set",
                map("new_password", "Phone456!"), token).getStatusCodeValue());

        // 之后可用用户名（手机号）+ 密码登录
        ResponseEntity<String> pwdLogin = call(HttpMethod.POST, "/api/customer/login",
                map("username", phone, "password", "Phone123!"), null);
        assertEquals(200, pwdLogin.getStatusCodeValue(), pwdLogin.getBody());
        assertTrue(body(pwdLogin).path("customer").path("has_password").asBoolean());
    }

    @Test
    void existingRegisteredPhoneKeepsPassword() throws Exception {
        String phone = "13900002222";
        ResponseEntity<String> reg = call(HttpMethod.POST, "/api/customer/register",
                map("username", "existing_user", "password", "Pass1234!",
                        "phone", phone, "trade_location", "一号门"), null);
        assertEquals(200, reg.getStatusCodeValue(), reg.getBody());

        String code = smsCode(phone);
        ResponseEntity<String> login = call(HttpMethod.POST, "/api/customer/phone-login",
                map("phone", phone, "code", code), null);
        assertEquals(200, login.getStatusCodeValue(), login.getBody());
        JsonNode loginBody = body(login);
        assertFalse(loginBody.path("is_new").asBoolean());
        assertEquals("existing_user", loginBody.path("customer").path("username").asText());
        assertTrue(loginBody.path("customer").path("has_password").asBoolean());
    }
}
