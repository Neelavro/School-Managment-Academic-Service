package com.example.academic_service.config;

import org.springframework.context.annotation.Configuration;
import com.example.academic_service.security.AccessGuard;
import com.example.academic_service.security.AccessLogInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final AccessGuard accessGuard;
    private final AccessLogInterceptor accessLogInterceptor;

    public WebConfig(AccessGuard accessGuard, AccessLogInterceptor accessLogInterceptor) {
        this.accessGuard = accessGuard;
        this.accessLogInterceptor = accessLogInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(accessGuard).addPathPatterns("/api/**");
        registry.addInterceptor(accessLogInterceptor).addPathPatterns("/api/**");
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/images/**")
                .addResourceLocations("file:/var/www/student-service-images/");
    }
}