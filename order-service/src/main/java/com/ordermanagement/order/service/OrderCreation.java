package com.ordermanagement.order.service;

import com.ordermanagement.order.domain.Order;

/**
 * Result of a create request.
 *
 * @param replayed true when the order was created by an earlier request with the same Idempotency-Key
 */
public record OrderCreation(Order order, boolean replayed) {
}
