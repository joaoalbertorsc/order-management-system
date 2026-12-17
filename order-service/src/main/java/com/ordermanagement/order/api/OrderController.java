package com.ordermanagement.order.api;

import com.ordermanagement.order.api.dto.CreateOrderRequest;
import com.ordermanagement.order.api.dto.OrderResponse;
import com.ordermanagement.order.domain.Order;
import com.ordermanagement.order.service.OrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ProblemDetail;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/orders")
@Tag(name = "Orders", description = "Write side: accepts orders and publishes them to Kafka")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    /**
     * Accepts a new order. Returns 202 because the order is persisted asynchronously by the processing-service.
     */
    @Operation(summary = "Create an order",
            description = "Validates the order and publishes it to the `pedidos` topic. The order shows up in the "
                    + "processing-service once it has been consumed.")
    @ApiResponse(responseCode = "202", description = "Order accepted and confirmed by Kafka")
    @ApiResponse(responseCode = "400", description = "Invalid fields, one error per field", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "422", description = "Breaks a business rule, such as the maximum order total",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", description = "Kafka unavailable; when the circuit breaker is open, "
            + "the `Retry-After` header says when to try again", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public OrderResponse createOrder(@Valid @RequestBody CreateOrderRequest request) {
        Order order = orderService.createOrder(request.toCustomer(), request.toItems());
        return OrderResponse.from(order);
    }
}
