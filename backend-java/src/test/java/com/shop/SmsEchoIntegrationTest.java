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
 * 短信验证码回显开关：生产配置 SHOP_SMS_ECHO_CODE=false 时，响应中不得包含验证码。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SmsEchoIntegrationTest {

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        Path dataDir = Files.createTempDirectory("shop-sms-test-");
        registry.add("SHOP_DATA_DIR", dataDir::toString);
        registry.add("SHOP_DB_PATH", () -> dataDir.resolve("shop.db").toString());
        registry.add("SHOP_UPLOAD_DIR", () -> dataDir.resolve("uploads").toString());
        registry.add("SHOP_SMS_ECHO_CODE", () -> "false");
    }

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private ObjectMapper json;

    @Test
    void smsCodeIsNotEchoedWhenDisabled() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("phone", "13800001234");
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> response = rest.postForEntity(
                "http://127.0.0.1:" + port + "/api/customer/sms-code",
                new HttpEntity<>(body, headers), String.class);

        assertEquals(200, response.getStatusCodeValue(), response.getBody());
        JsonNode payload = json.readTree(response.getBody());
        assertTrue(payload.path("expires_in_seconds").asInt() > 0);
        assertFalse(payload.has("code"), "关闭回显后响应不应包含验证码");
        assertEquals("验证码已发送", payload.path("message").asText());
    }
}
