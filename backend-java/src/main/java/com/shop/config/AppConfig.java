package com.shop.config;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * 后端配置：路径、卖家初始账号、安全参数。
 *
 * <p>与 Python 版一致，全部支持环境变量覆盖（SHOP_*），便于测试与部署。
 */
@Component
public class AppConfig {

    private static final Set<String> ALLOWED_IMAGE_EXT = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(".jpg", ".jpeg", ".png")));
    private static final Set<String> ALLOWED_MEDIA_EXT = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(".jpg", ".jpeg", ".png", ".gif", ".webp", ".mp4", ".webm")));

    private final Path dataDir;
    private final Path dbPath;
    private final Path uploadDir;
    private final String sellerUsername;
    private final String sellerPassword;
    private final String secretKey;
    private final int tokenTtlSeconds;
    private final int maxImageBytes;
    private final int maxMediaBytes;
    private final int defaultPageSize;
    private final int maxPageSize;
    private final String agentToken;
    private final int agentCartTtlSeconds;
    private final String internalToken;
    private final String agentServiceUrl;
    private final String publicBaseUrl;
    private final boolean smsEchoCode;

    /** ACP 智能体协议版本，固定值（FR-004）。 */
    public static final String AGENT_API_VERSION = "2026-11-19";

    public AppConfig(Environment env) {
        this.dataDir = Paths.get(value(env, "SHOP_DATA_DIR", "shop.data-dir", "data"))
                .toAbsolutePath().normalize();
        this.dbPath = Paths.get(value(env, "SHOP_DB_PATH", "shop.db-path",
                this.dataDir.resolve("shop-v2.db").toString())).toAbsolutePath().normalize();
        this.uploadDir = Paths.get(value(env, "SHOP_UPLOAD_DIR", "shop.upload-dir",
                this.dataDir.resolve("uploads").toString())).toAbsolutePath().normalize();

        this.sellerUsername = value(env, "SHOP_SELLER_USERNAME", "shop.seller-username", "seller");
        this.sellerPassword = value(env, "SHOP_SELLER_PASSWORD", "shop.seller-password", "seller123");
        this.secretKey = value(env, "SHOP_SECRET_KEY", "shop.secret-key", "dev-secret-key-change-me");
        this.tokenTtlSeconds = intValue(env, "SHOP_TOKEN_TTL_SECONDS", "shop.token-ttl-seconds", 12 * 3600);
        this.maxImageBytes = intValue(env, "SHOP_MAX_IMAGE_BYTES", "shop.max-image-bytes", 5 * 1024 * 1024);
        this.maxMediaBytes = intValue(env, "SHOP_MAX_MEDIA_BYTES", "shop.max-media-bytes", 50 * 1024 * 1024);
        this.defaultPageSize = intValue(env, "SHOP_DEFAULT_PAGE_SIZE", "shop.default-page-size", 10);
        this.maxPageSize = intValue(env, "SHOP_MAX_PAGE_SIZE", "shop.max-page-size", 100);
        this.agentToken = value(env, "SHOP_AGENT_TOKEN", "shop.agent-token", "acp-demo-token-2026");
        this.agentCartTtlSeconds = intValue(env, "SHOP_AGENT_CART_TTL_SECONDS",
                "shop.agent-cart-ttl-seconds", 24 * 3600);
        // Java 与 TS 智能体服务之间的内部鉴权；生产环境必须通过环境变量覆盖
        this.internalToken = value(env, "SHOP_INTERNAL_TOKEN", "shop.internal-token",
                "dev-internal-token-change-me");
        this.agentServiceUrl = value(env, "SHOP_AGENT_SERVICE_URL", "shop.agent-service-url",
                "http://127.0.0.1:7001");
        this.publicBaseUrl = value(env, "SHOP_PUBLIC_BASE_URL", "shop.public-base-url", "");
        this.smsEchoCode = boolValue(env, "SHOP_SMS_ECHO_CODE", "shop.sms-echo-code", true);
    }

    private static String value(Environment env, String envName, String propName, String fallback) {
        String raw = env.getProperty(envName);
        if (raw == null || raw.trim().isEmpty()) {
            raw = env.getProperty(propName);
        }
        return (raw == null || raw.trim().isEmpty()) ? fallback : raw.trim();
    }

    private static int intValue(Environment env, String envName, String propName, int fallback) {
        String raw = value(env, envName, propName, null);
        return raw == null ? fallback : Integer.parseInt(raw);
    }

    private static boolean boolValue(Environment env, String envName, String propName, boolean fallback) {
        String raw = value(env, envName, propName, null);
        return raw == null ? fallback : Boolean.parseBoolean(raw);
    }

    @PostConstruct
    public void ensureDirs() {
        try {
            Files.createDirectories(dataDir);
            Files.createDirectories(uploadDir);
            Path parent = dbPath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
        } catch (Exception e) {
            throw new IllegalStateException("无法创建数据目录：" + e.getMessage(), e);
        }
    }

    public Path getDataDir() {
        return dataDir;
    }

    public Path getDbPath() {
        return dbPath;
    }

    public Path getUploadDir() {
        return uploadDir;
    }

    public String getSellerUsername() {
        return sellerUsername;
    }

    public String getSellerPassword() {
        return sellerPassword;
    }

    public String getSecretKey() {
        return secretKey;
    }

    public int getTokenTtlSeconds() {
        return tokenTtlSeconds;
    }

    public int getMaxImageBytes() {
        return maxImageBytes;
    }

    public int getMaxMediaBytes() {
        return maxMediaBytes;
    }

    public int getDefaultPageSize() {
        return defaultPageSize;
    }

    public int getMaxPageSize() {
        return maxPageSize;
    }

    /** 智能体 Bearer Token 明文，仅启动时用于登记摘要，不落库明文。 */
    public String getAgentToken() {
        return agentToken;
    }

    public int getAgentCartTtlSeconds() {
        return agentCartTtlSeconds;
    }

    /** Java → TS 智能体服务的内部 token。 */
    public String getInternalToken() {
        return internalToken;
    }

    /** TS 智能体服务地址，仅内网可达。 */
    public String getAgentServiceUrl() {
        return agentServiceUrl;
    }

    /** 对外公网地址（如 https://shop.example.com）；为空时回落到请求域名，便于本地开发。 */
    public String getPublicBaseUrl() {
        return publicBaseUrl;
    }

    /** 是否在发送验证码的响应里回显验证码（仅开发环境；生产设为 false）。 */
    public boolean isSmsEchoCode() {
        return smsEchoCode;
    }

    public Set<String> getAllowedImageExt() {
        return ALLOWED_IMAGE_EXT;
    }

    public Set<String> getAllowedMediaExt() {
        return ALLOWED_MEDIA_EXT;
    }
}
