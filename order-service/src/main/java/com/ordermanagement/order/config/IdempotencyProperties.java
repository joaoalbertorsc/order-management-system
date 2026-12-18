package com.ordermanagement.order.config;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * How long this service remembers the {@code Idempotency-Key} of each order.
 *
 * @param ttl     how long a retry with the same key gets the original response back
 * @param maxKeys most keys kept in memory; the oldest are dropped first
 */
@Validated
@ConfigurationProperties(prefix = "app.orders.idempotency")
public record IdempotencyProperties(@NotNull Duration ttl, @Positive long maxKeys) {
}
