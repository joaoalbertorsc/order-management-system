package com.ordermanagement.order.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.ordermanagement.order.config.IdempotencyProperties;
import com.ordermanagement.order.domain.Customer;
import com.ordermanagement.order.domain.Order;
import com.ordermanagement.order.domain.OrderItem;
import com.ordermanagement.order.exception.IdempotencyKeyReusedException;
import com.ordermanagement.order.messaging.OrderEventPublisher;
import com.ordermanagement.order.validation.OrderValidationRule;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.StringJoiner;
import java.util.UUID;

@Service
public class OrderService {

    private final List<OrderValidationRule> validationRules;
    private final OrderEventPublisher eventPublisher;
    private final Clock clock;
    /** Orders already created for each Idempotency-Key, with the request that created them. */
    private final Cache<String, KeyedOrder> ordersByIdempotencyKey;

    public OrderService(List<OrderValidationRule> validationRules, OrderEventPublisher eventPublisher, Clock clock,
                        IdempotencyProperties idempotency) {
        this.validationRules = validationRules;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
        this.ordersByIdempotencyKey = Caffeine.newBuilder()
                .expireAfterWrite(idempotency.ttl())
                .maximumSize(idempotency.maxKeys())
                .build();
    }

    /**
     * Builds a new order, checks it against every business rule and publishes it for the downstream services.
     */
    public Order createOrder(Customer customer, List<OrderItem> items) {
        return createAndPublish(UUID.randomUUID().toString(), customer, items);
    }

    /**
     * Same as {@link #createOrder(Customer, List)}, but a retry with the same key returns the order created the
     * first time instead of creating another one.
     * <p>
     * The order id is derived from the key and the order itself, so even a retry this service no longer remembers
     * (after a restart, or on another instance) publishes the same id, and the order is stored only once. A
     * different order sent with a forgotten key gets its own id instead of being taken for a duplicate.
     *
     * @throws IdempotencyKeyReusedException if the key was already used for a different order
     */
    public OrderCreation createOrder(Customer customer, List<OrderItem> items, String idempotencyKey) {
        KeyedRequest request = new KeyedRequest(customer, items);
        boolean[] created = {false};
        // Blocks concurrent requests with the same key until the first one is done. A failed publish stores
        // nothing, so the client can retry with the same key.
        KeyedOrder keyed = ordersByIdempotencyKey.get(idempotencyKey, key -> {
            created[0] = true;
            return new KeyedOrder(request, createAndPublish(orderIdFor(key, request), customer, items));
        });
        if (!keyed.request().equals(request)) {
            throw new IdempotencyKeyReusedException(idempotencyKey);
        }
        return new OrderCreation(keyed.order(), !created[0]);
    }

    private Order createAndPublish(String orderId, Customer customer, List<OrderItem> items) {
        // MongoDB keeps milliseconds only; truncating here makes every service show the same timestamp
        Instant createdAt = Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
        Order order = Order.create(orderId, customer, items, createdAt);
        validationRules.forEach(rule -> rule.validate(order));
        eventPublisher.publishOrderCreated(order);
        return order;
    }

    private static String orderIdFor(String idempotencyKey, KeyedRequest request) {
        StringJoiner source = new StringJoiner("\u0000")
                .add(idempotencyKey)
                .add(request.customer().name())
                .add(request.customer().email());
        request.items().forEach(item -> source
                .add(item.productId())
                .add(item.productName())
                .add(String.valueOf(item.quantity()))
                .add(item.unitPrice().toPlainString()));
        return UUID.nameUUIDFromBytes(source.toString().getBytes(StandardCharsets.UTF_8)).toString();
    }

    private record KeyedRequest(Customer customer, List<OrderItem> items) {
    }

    private record KeyedOrder(KeyedRequest request, Order order) {
    }
}
