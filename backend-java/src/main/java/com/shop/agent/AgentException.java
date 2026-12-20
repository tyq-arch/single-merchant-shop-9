package com.shop.agent;

/**
 * ACP 智能体接入异常：统一转换为 {@code {type, code, message, param}}（FR-005）。
 */
public class AgentException extends RuntimeException {

    private final int status;
    private final String code;
    private final String param;
    private final java.util.Map<String, Object> data;

    public AgentException(int status, String code, String message) {
        this(status, code, message, null, null);
    }

    public AgentException(int status, String code, String message, String param) {
        this(status, code, message, param, null);
    }

    public AgentException(int status, String code, String message, String param,
                          java.util.Map<String, Object> data) {
        super(message);
        this.status = status;
        this.code = code;
        this.param = param;
        this.data = data;
    }

    public int getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public String getParam() {
        return param;
    }

    /** 附加数据（如 ORDER_ALREADY_EXISTS 返回的原订单对象）。 */
    public java.util.Map<String, Object> getData() {
        return data;
    }

    /**
     * 构造与异常处理器一致的扁平错误对象 {@code {type, code, message, param}}，
     * 供幂等缓存复用（如 ORDER_ALREADY_EXISTS 的 409 响应也按 key 缓存）。
     */
    public java.util.Map<String, Object> toErrorBody() {
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("type", getType());
        body.put("code", code);
        body.put("message", getMessage());
        body.put("param", param);
        if (data != null) {
            body.put("order", data);
        }
        return body;
    }

    /**
     * 错误类型：对齐 ACP 的 type 枚举（invalid_request / request_not_idempotent / processing_error）。
     * 注意 409 并非一律 request_not_idempotent：STOCK_NOT_ENOUGH 仍为 invalid_request，
     * 仅 ORDER_ALREADY_EXISTS 是 request_not_idempotent。
     */
    public String getType() {
        if ("ORDER_ALREADY_EXISTS".equals(code)) {
            return "request_not_idempotent";
        }
        if (status >= 500) {
            return "processing_error";
        }
        return "invalid_request";
    }

    public static AgentException unauthorized(String message) {
        return new AgentException(401, "UNAUTHORIZED", message, null);
    }

    public static AgentException invalidParams(String message, String param) {
        return new AgentException(400, "INVALID_PARAMS", message, param);
    }

    public static AgentException notFound(String code, String message) {
        return new AgentException(404, code, message, null);
    }

    public static AgentException stockNotEnough(String message, String param) {
        return new AgentException(409, "STOCK_NOT_ENOUGH", message, param);
    }

    public static AgentException sessionNotCancelable(String message) {
        return new AgentException(405, "SESSION_NOT_CANCELABLE", message, null);
    }

    public static AgentException orderAlreadyExists(String message, java.util.Map<String, Object> order) {
        return new AgentException(409, "ORDER_ALREADY_EXISTS", message, null, order);
    }

    public static AgentException internal(String message) {
        return new AgentException(500, "INTERNAL_ERROR", message, null);
    }
}