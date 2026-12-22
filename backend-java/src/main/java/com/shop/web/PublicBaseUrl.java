package com.shop.web;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import com.shop.config.AppConfig;

/**
 * 对外地址解析：优先使用配置的公网地址（如 https 反代域名），
 * 未配置时回落到当前请求的域名，保证本地开发与测试无需额外配置。
 *
 * <p>用于智能体的 continue_url、permalink_url、feed 图片绝对地址等需要公网可访问的字段。
 */
@Component
public class PublicBaseUrl {

    private final AppConfig config;

    public PublicBaseUrl(AppConfig config) {
        this.config = config;
    }

    public String resolve() {
        String configured = config.getPublicBaseUrl();
        if (configured != null && !configured.trim().isEmpty()) {
            String value = configured.trim();
            while (value.endsWith("/")) {
                value = value.substring(0, value.length() - 1);
            }
            return value;
        }
        return ServletUriComponentsBuilder.fromCurrentContextPath().build().toUriString();
    }
}
