package com.shop.web;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.shop.errors.ValidationException;

/**
 * 参数校验：错误结构对齐 FastAPI 的 422 响应。
 */
public final class Validation {

    /** 手机号：11 位，1 开头、第二位 3-9。 */
    private static final Pattern MOBILE = Pattern.compile("^1[3-9]\\d{9}$");
    /** 座机（带区号）：去掉分隔符后为 0 开头的 10~12 位。 */
    private static final Pattern LANDLINE = Pattern.compile("^0\\d{9,11}$");
    /** 座机（不带区号）：7~8 位本地号码。 */
    private static final Pattern LOCAL_PHONE = Pattern.compile("^\\d{7,8}$");
    /** 号码中允许出现的字符：数字、+、短横线、半角/全角空格、半角/全角括号。 */
    private static final Pattern PHONE_CHARS = Pattern.compile("[0-9+\\-\\s()（）\\u00A0\\u3000]+");
    /** 归一化时需要移除的分隔符。 */
    private static final Pattern PHONE_SEPARATOR = Pattern.compile("[\\s\\-()（）\\u00A0\\u3000]");
    /** 密码字符类别：大写、小写、数字、特殊字符。 */
    private static final Pattern PASSWORD_UPPER = Pattern.compile("[A-Z]");
    private static final Pattern PASSWORD_LOWER = Pattern.compile("[a-z]");
    private static final Pattern PASSWORD_DIGIT = Pattern.compile("\\d");
    private static final Pattern PASSWORD_SPECIAL = Pattern.compile("[^A-Za-z0-9]");
    /** 游客匿名会话标识：8~64 位字母、数字、下划线或短横线。 */
    private static final Pattern GUEST_ID = Pattern.compile("[A-Za-z0-9_-]{8,64}");

    private Validation() {
    }

    public static ValidationException error(String location, String field, String message) {
        Map<String, Object> detail = new LinkedHashMap<>();
        List<String> loc = new ArrayList<>();
        loc.add(location);
        loc.add(field);
        detail.put("loc", loc);
        detail.put("msg", message);
        detail.put("type", "value_error");
        return new ValidationException(message, Collections.singletonList(detail));
    }

    /** 文本必填 + 长度限制 + 去首尾空白。 */
    public static String text(String value, String location, String field, int min, int max, String label) {
        if (value == null || value.trim().isEmpty()) {
            throw error(location, field, label + "不能为空");
        }
        String trimmed = value.trim();
        if (trimmed.length() < min) {
            throw error(location, field, label + "长度不能少于 " + min + " 个字符");
        }
        if (trimmed.length() > max) {
            throw error(location, field, label + "长度不能超过 " + max + " 个字符");
        }
        return trimmed;
    }

    public static void optionalLength(String value, String location, String field, int max, String label) {
        if (value != null && value.length() > max) {
            throw error(location, field, label + "长度不能超过 " + max + " 个字符");
        }
    }

    /**
     * 联系电话校验：接受手机号、带区号座机、7~8 位本地座机，
     * 允许 +86 前缀、空格、短横线与括号。校验通过后返回归一化号码
     * （仅保留数字，并去掉 +86 前缀），便于保存、搜索与脱敏。
     */
    public static String phone(String value, String location, String field) {
        if (value == null || value.trim().isEmpty()) {
            throw error(location, field, "联系电话不能为空");
        }
        String raw = value.trim();
        if (!PHONE_CHARS.matcher(raw).matches()) {
            throw error(location, field, "联系电话格式不正确");
        }
        String digits = PHONE_SEPARATOR.matcher(raw).replaceAll("");
        if (digits.startsWith("+86")) {
            digits = digits.substring(3);
        } else if (digits.startsWith("86") && digits.length() > 11) {
            digits = digits.substring(2);
        }
        if (!MOBILE.matcher(digits).matches()
                && !LANDLINE.matcher(digits).matches()
                && !LOCAL_PHONE.matcher(digits).matches()) {
            throw error(location, field, "联系电话格式不正确");
        }
        return digits;
    }

    /** 手机号（仅 11 位移动号码，用于验证码登录）：归一化后返回 11 位数字。 */
    public static String mobile(String value, String location, String field) {
        if (value == null || value.trim().isEmpty()) {
            throw error(location, field, "手机号不能为空");
        }
        String raw = value.trim();
        if (!PHONE_CHARS.matcher(raw).matches()) {
            throw error(location, field, "手机号格式不正确");
        }
        String digits = PHONE_SEPARATOR.matcher(raw).replaceAll("");
        if (digits.startsWith("+86")) {
            digits = digits.substring(3);
        } else if (digits.startsWith("86") && digits.length() > 11) {
            digits = digits.substring(2);
        }
        if (!MOBILE.matcher(digits).matches()) {
            throw error(location, field, "手机号格式不正确");
        }
        return digits;
    }

    /**
     * 密码校验：长度 8~128 位，且至少包含大写字母、小写字母、数字、
     * 特殊字符中的 3 类（C-29）。
     */
    public static String password(String value, String location, String field) {
        String password = text(value, location, field, 8, 128, "密码");
        int classes = 0;
        if (PASSWORD_UPPER.matcher(password).find()) {
            classes++;
        }
        if (PASSWORD_LOWER.matcher(password).find()) {
            classes++;
        }
        if (PASSWORD_DIGIT.matcher(password).find()) {
            classes++;
        }
        if (PASSWORD_SPECIAL.matcher(password).find()) {
            classes++;
        }
        if (classes < 3) {
            throw error(location, field,
                    "密码强度不足：至少包含大写字母、小写字母、数字、特殊字符中的 3 类");
        }
        return password;
    }

    /** 价格校验并转换为分：大于 0、不超过 9999999、最多两位小数。 */
    public static int priceCents(Double value, String location, String field) {
        if (value == null) {
            throw error(location, field, "价格不能为空");
        }
        if (value <= 0) {
            throw error(location, field, "价格必须大于 0");
        }
        if (value > 9_999_999d) {
            throw error(location, field, "价格不能超过 9999999");
        }
        java.math.BigDecimal decimal = java.math.BigDecimal.valueOf(value);
        if (decimal.stripTrailingZeros().scale() > 2) {
            throw error(location, field, "价格最多保留两位小数");
        }
        return decimal.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).intValueExact();
    }

    /** 库存校验：必填且为非负整数。 */
    public static int stock(Integer value, String location, String field) {
        if (value == null) {
            throw error(location, field, "库存不能为空");
        }
        if (value < 0) {
            throw error(location, field, "库存不能为负数");
        }
        return value;
    }

    /** 购物车数量：默认 1，范围 1~99（TBD-11）。 */
    public static int quantity(Integer value, String location, String field) {
        if (value == null) {
            return 1;
        }
        return requiredQuantity(value, location, field);
    }

    /** 购物车数量：必填，范围 1~99（TBD-11）。 */
    public static int requiredQuantity(Integer value, String location, String field) {
        if (value == null) {
            throw error(location, field, "数量不能为空");
        }
        if (value < 1) {
            throw error(location, field, "数量必须大于 0");
        }
        if (value > 99) {
            throw error(location, field, "单条数量不能超过 99 件");
        }
        return value;
    }

    /** 游客匿名会话标识（未登录临时收藏/加购）。 */
    public static String guestId(String value) {
        if (value == null || value.trim().isEmpty()) {
            throw error("header", "X-Guest-Id", "未登录临时预选需要提供游客会话标识");
        }
        String id = value.trim();
        if (!GUEST_ID.matcher(id).matches()) {
            throw error("header", "X-Guest-Id", "游客会话标识格式不正确");
        }
        return id;
    }

    /** 批量商品 ID：不能为空。 */
    public static List<String> productIds(List<String> values) {
        if (values == null || values.isEmpty()) {
            throw error("body", "product_ids", "请至少选择一件商品");
        }
        return values;
    }

    public static int page(String raw) {
        if (raw == null || raw.isEmpty()) {
            return 1;
        }
        int value;
        try {
            value = Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            throw error("query", "page", "page 必须为整数");
        }
        if (value < 1) {
            throw error("query", "page", "page 必须大于等于 1");
        }
        return value;
    }

    public static int pageSize(String raw, int defaultSize, int maxSize) {
        if (raw == null || raw.isEmpty()) {
            return defaultSize;
        }
        int value;
        try {
            value = Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            throw error("query", "page_size", "page_size 必须为整数");
        }
        if (value < 1 || value > maxSize) {
            throw error("query", "page_size", "page_size 必须在 1 到 " + maxSize + " 之间");
        }
        return value;
    }
}