package com.ordermanagement.order.config;

import com.ordermanagement.order.api.OrderRateLimitInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final OrderRateLimitInterceptor orderRateLimitInterceptor;

    public WebConfig(OrderRateLimitInterceptor orderRateLimitInterceptor) {
        this.orderRateLimitInterceptor = orderRateLimitInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(orderRateLimitInterceptor).addPathPatterns("/orders");
    }
}
