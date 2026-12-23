package com.shop.config;

import java.time.Duration;

import com.shop.web.internal.InternalAuthInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web 配置：上传图片静态映射、跨域与内部接口鉴权。
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final AppConfig config;
    private final InternalAuthInterceptor internalAuth;

    public WebConfig(AppConfig config, InternalAuthInterceptor internalAuth) {
        this.config = config;
        this.internalAuth = internalAuth;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // 内部接口只给 TS 智能体服务使用，公网不应可达
        registry.addInterceptor(internalAuth).addPathPatterns("/internal/**");
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // 商品图按文件名区分，内容不会变，给长缓存：复访时浏览器直接用本地副本，
        // 弱网/隧道环境下这一项能把图片流量降到接近 0。
        registry.addResourceHandler("/uploads/**")
                .addResourceLocations(config.getUploadDir().toUri().toString())
                .setCacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePublic());
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
                .allowedOriginPatterns("*")
                // PATCH 必须列进来：购物车改数量用 PATCH，缺了会被 Spring 判为
                // "Invalid CORS request" 直接 403（开发期经 vite 代理仍带 Origin）。
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS")
                .allowedHeaders("*")
                .maxAge(3600);
    }
}
