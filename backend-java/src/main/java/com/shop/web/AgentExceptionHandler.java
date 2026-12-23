package com.shop.web;

import com.shop.agent.AgentException;
import com.shop.web.internal.InternalDataController;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 智能体接口专用异常处理：错误对象为扁平结构 {@code {type, code, message, param}}（FR-005），
 * 与商城既有的 {@code {error:{...}}} 结构隔离。
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = {
        AgentCartController.class,
        AgentFeedController.class,
        AgentCheckoutController.class,
        AgentChatController.class,
        InternalDataController.class
})
public class AgentExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(AgentExceptionHandler.class);

    @ExceptionHandler(AgentException.class)
    public ResponseEntity<Map<String, Object>> handleAgent(AgentException e) {
        return ResponseEntity.status(e.getStatus()).body(e.toErrorBody());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadable(HttpMessageNotReadableException e) {
        return ResponseEntity.status(400)
                .body(error("invalid_request", "INVALID_PARAMS", "请求体不是合法的 JSON", "body"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleUnexpected(Exception e) {
        log.error("智能体接口未处理异常", e);
        return ResponseEntity.status(500)
                .body(error("processing_error", "INTERNAL_ERROR", "服务器内部错误", null));
    }

    private Map<String, Object> error(String type, String code, String message, String param) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", type);
        body.put("code", code);
        body.put("message", message);
        body.put("param", param);
        return body;
    }
}
