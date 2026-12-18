package com.ordermanagement.order.api;

import com.ordermanagement.order.api.dto.CreateOrderRequest;
import com.ordermanagement.order.api.dto.OrderResponse;
import com.ordermanagement.order.domain.Order;
import com.ordermanagement.order.service.OrderCreation;
import com.ordermanagement.order.service.OrderService;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.ProblemDetail;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/orders")
@Tag(name = "Orders", description = "Write side: accepts orders and publishes them to Kafka")
public class OrderController {

    static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    static final String REPLAYED_HEADER = "Idempotent-Replayed";
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 255;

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
    @ApiResponse(responseCode = "202", description = "Order accepted and confirmed by Kafka, or the order an earlier "
            + "request with the same Idempotency-Key created", headers = @Header(name = REPLAYED_HEADER,
            description = "`true` when the response is a replay of an earlier request with the same key",
            schema = @Schema(type = "boolean")))
    @ApiResponse(responseCode = "400", description = "Invalid fields, one error per field", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "422", description = "Breaks a business rule, such as the maximum order total, "
            + "or reuses an Idempotency-Key for a different order",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = "Too many orders per second; the `Retry-After` header says when "
            + "to try again", content = @Content(mediaType = "application/problem+json",
            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", description = "Kafka unavailable; when the circuit breaker is open, "
            + "the `Retry-After` header says when to try again", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping
    public ResponseEntity<OrderResponse> createOrder(
            @Parameter(description = "Any unique value (a UUID, for example) the client chooses per order and sends "
                    + "again on every retry, so a retry never creates a second order. Remembered for 24 hours.")
            @RequestHeader(value = IDEMPOTENCY_KEY_HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request) {
        if (idempotencyKey == null) {
            Order order = orderService.createOrder(request.toCustomer(), request.toItems());
            return ResponseEntity.accepted().body(OrderResponse.from(order));
        }
        if (idempotencyKey.isBlank() || idempotencyKey.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    IDEMPOTENCY_KEY_HEADER + " must have 1 to " + MAX_IDEMPOTENCY_KEY_LENGTH + " characters");
        }
        OrderCreation creation = orderService.createOrder(request.toCustomer(), request.toItems(), idempotencyKey);
        return ResponseEntity.accepted()
                .header(REPLAYED_HEADER, String.valueOf(creation.replayed()))
                .body(OrderResponse.from(creation.order()));
    }
}
