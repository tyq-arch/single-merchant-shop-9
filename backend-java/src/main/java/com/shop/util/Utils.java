package com.shop.util;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * 通用工具函数。
 */
public final class Utils {

    private static final DateTimeFormatter ISO_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private Utils() {
    }

    public static String newId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    public static LocalDateTime now() {
        return LocalDateTime.now().withNano(0);
    }

    public static String nowIso() {
        return now().format(ISO_FORMAT);
    }

    public static String toIso(LocalDateTime value) {
        return value == null ? null : value.format(ISO_FORMAT);
    }

    public static LocalDateTime parseIso(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return LocalDateTime.parse(value, ISO_FORMAT);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 转义 SQL LIKE 元字符（% _ \），配合 {@code LIKE ? ESCAPE '\'} 使用，
     * 保证关键词按字面匹配（BUG-002）。
     */
    public static String escapeLike(String keyword) {
        if (keyword == null) {
            return null;
        }
        return keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /** 构造 LIKE 模糊匹配参数。 */
    public static String likePattern(String keyword) {
        return "%" + escapeLike(keyword) + "%";
    }

    /** 手机号脱敏：保留前 3 位与后 4 位（FR-019 / NFR-003）。 */
    public static String maskPhone(String phone) {
        if (phone == null || phone.isEmpty()) {
            return phone;
        }
        if (phone.length() >= 7) {
            return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
        }
        return "***";
    }

    /** 价格（元）转分，四舍五入。 */
    public static int centsFromPrice(double price) {
        return BigDecimal.valueOf(price)
                .multiply(BigDecimal.valueOf(100))
                .setScale(0, RoundingMode.HALF_UP)
                .intValue();
    }

    /** 分转价格（元）。 */
    public static Double priceFromCents(Integer cents) {
        if (cents == null) {
            return null;
        }
        return cents / 100.0;
    }

    /** ISO 8601 UTC 时间（含 Z 后缀），用于智能体接入协议层（FR-007）。 */
    public static String nowIsoUtc() {
        return toIsoUtc(Instant.now());
    }

    /** 将时刻格式化为 ISO 8601 UTC（含 Z 后缀）。 */
    public static String toIsoUtc(Instant value) {
        return value == null ? null : DateTimeFormatter.ISO_INSTANT.format(value);
    }

    /** 精确「元→分」：以 BigDecimal 避免浮点误差（NFR-005）。 */
    public static int centsFromPrice(BigDecimal price) {
        if (price == null) {
            throw new IllegalArgumentException("价格不能为空");
        }
        return price.movePointRight(2).setScale(0, RoundingMode.HALF_UP).intValue();
    }

    /** 精确「分→元」：返回 BigDecimal 避免浮点误差（NFR-005）。 */
    public static BigDecimal priceFromCentsExact(Integer cents) {
        if (cents == null) {
            return null;
        }
        return BigDecimal.valueOf(cents).movePointLeft(2);
    }
}