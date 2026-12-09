package com.shop.agent;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * ACP 时间格式：库内为 {@code yyyy-MM-dd HH:mm:ss}（服务器本地时区），
 * 协议层统一转为 ISO 8601 UTC（FR-007）。
 */
final class AgentTime {

    private static final DateTimeFormatter DB_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter ISO_UTC =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'");

    private AgentTime() {
    }

    static String iso(String dbValue) {
        if (dbValue == null || dbValue.trim().isEmpty()) {
            return null;
        }
        LocalDateTime local = LocalDateTime.parse(dbValue.trim(), DB_FORMAT);
        return local.atZone(ZoneId.systemDefault())
                .withZoneSameInstant(ZoneOffset.UTC)
                .format(ISO_UTC);
    }

    static String db(LocalDateTime value) {
        return value.format(DB_FORMAT);
    }

    static boolean isExpired(String expiresAt, String now) {
        return expiresAt != null && expiresAt.compareTo(now) <= 0;
    }
}
