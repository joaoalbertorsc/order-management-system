package com.ordermanagement.order.api.dto;

import com.ordermanagement.order.domain.OrderItem;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record OrderItemRequest(
        @NotBlank @Size(max = 64) String productId,
        @NotBlank @Size(max = 120) String productName,
        @NotNull @Positive @Max(1000) Integer quantity,
        @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal unitPrice) {

    /** Strips before validation: @NotBlank does not see Unicode spaces as blank. */
    public OrderItemRequest {
        productId = productId == null ? null : productId.strip();
        productName = productName == null ? null : productName.strip();
    }

    public OrderItem toOrderItem() {
        // Always two decimals, so 10 and 10.00 are the same price when a retried order is compared
        return new OrderItem(productId, productName, quantity, unitPrice.setScale(2));
    }
}
