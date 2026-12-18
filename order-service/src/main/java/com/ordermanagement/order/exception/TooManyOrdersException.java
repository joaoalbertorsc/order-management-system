package com.ordermanagement.order.exception;

import java.time.Duration;

/** The service already received as many orders as it accepts in the current period. */
public class TooManyOrdersException extends RuntimeException {

    private final Duration retryAfter;

    public TooManyOrdersException(Duration retryAfter) {
        super("Order rate limit reached");
        this.retryAfter = retryAfter;
    }

    public Duration getRetryAfter() {
        return retryAfter;
    }
}
