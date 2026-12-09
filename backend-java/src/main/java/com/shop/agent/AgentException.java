package com.shop.agent;

/**
 * ACP 智能体接入异常：统一转换为 {@code {type, code, message, param}}（FR-005）。
 */
public class AgentException extends RuntimeException {

    private final int status;
    private final String code;
    private final String param;

    public AgentException(int status, String code, String message) {
        this(status, code, message, null);
    }

    public AgentException(int status, String code, String message, String param) {
        super(message);
        this.status = status;
        this.code = code;
        this.param = param;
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

    /** 错误类型：对齐 ACP 的 type 枚举（invalid_request / request_not_idempotent / processing_error）。 */
    public String getType() {
        if (status == 409) {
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
}
