package com.ordermanagement.order.exception;

/** The client sent an {@code Idempotency-Key} it already used for a different order. */
public class IdempotencyKeyReusedException extends RuntimeException {

    public IdempotencyKeyReusedException(String key) {
        super("Idempotency-Key '" + key + "' was already used for a different order");
    }
}
