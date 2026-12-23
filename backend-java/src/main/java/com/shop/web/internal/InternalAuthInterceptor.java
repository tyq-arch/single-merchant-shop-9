package com.shop.web.internal;

import com.shop.agent.AgentException;
import com.shop.config.AppConfig;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 内部接口鉴权：只允许 TS 智能体服务携带 {@code X-Internal-Token} 访问。
 *
 * <p>这些接口不对外暴露，生产环境应在网络层禁止公网访问。
 */
@Component
public class InternalAuthInterceptor implements HandlerInterceptor {

    private final AppConfig config;

    public InternalAuthInterceptor(AppConfig config) {
        this.config = config;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String token = request.getHeader("X-Internal-Token");
        if (!safeEquals(token, config.getInternalToken())) {
            throw AgentException.unauthorized("内部接口鉴权失败");
        }
        return true;
    }

    private boolean safeEquals(String actual, String expected) {
        if (actual == null || expected == null) {
            return false;
        }
        return MessageDigest.isEqual(
                actual.getBytes(StandardCharsets.UTF_8),
                expected.getBytes(StandardCharsets.UTF_8));
    }
}
