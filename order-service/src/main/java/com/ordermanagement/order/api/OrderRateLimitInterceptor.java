package com.ordermanagement.order.api;

import com.ordermanagement.order.exception.TooManyOrdersException;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Refuses orders above the configured rate before their body is even read, so a burst cannot tie up
 * the threads and the Kafka producer. The limit is shared by all clients of this instance.
 */
@Component
public class OrderRateLimitInterceptor implements HandlerInterceptor {

    private final RateLimiter rateLimiter;

    public OrderRateLimitInterceptor(RateLimiterRegistry registry) {
        this.rateLimiter = registry.rateLimiter("create-order");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("POST".equals(request.getMethod()) && !rateLimiter.acquirePermission()) {
            throw new TooManyOrdersException(rateLimiter.getRateLimiterConfig().getLimitRefreshPeriod());
        }
        return true;
    }
}
