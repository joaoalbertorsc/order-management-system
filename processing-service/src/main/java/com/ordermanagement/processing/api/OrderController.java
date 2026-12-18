package com.ordermanagement.processing.api;

import com.ordermanagement.processing.api.dto.OrderResponse;
import com.ordermanagement.processing.api.dto.PageResponse;
import com.ordermanagement.processing.api.dto.UpdateOrderStatusRequest;
import com.ordermanagement.processing.domain.OrderStatus;
import com.ordermanagement.processing.service.OrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ProblemDetail;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read side of the system: orders become visible here once this service has consumed them from Kafka.
 */
@RestController
@RequestMapping("/orders")
@Tag(name = "Orders", description = "Read side: orders stored after being consumed from Kafka")
@ApiResponse(responseCode = "503", description = "MongoDB unavailable; retry after the `Retry-After` header",
        content = @Content(mediaType = "application/problem+json",
                schema = @Schema(implementation = ProblemDetail.class)))
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @Operation(summary = "List orders",
            description = "Newest first by default. Page size is capped at 100.")
    @ApiResponse(responseCode = "200", description = "One page of orders")
    @GetMapping
    public PageResponse<OrderResponse> listOrders(
            @Parameter(description = "Only orders in this status") @RequestParam(required = false) OrderStatus status,
            @ParameterObject @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return PageResponse.from(orderService.findOrders(status, pageable), OrderResponse::from);
    }

    @Operation(summary = "Get an order")
    @ApiResponse(responseCode = "200", description = "The order")
    @ApiResponse(responseCode = "404", description = "No order with this ID", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping("/{orderId}")
    public OrderResponse getOrder(@PathVariable String orderId) {
        return OrderResponse.from(orderService.findOrder(orderId));
    }

    @Operation(summary = "Update an order's status",
            description = "Only forward transitions of the order lifecycle are allowed.")
    @ApiResponse(responseCode = "200", description = "The updated order")
    @ApiResponse(responseCode = "400", description = "Missing or unknown status", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No order with this ID", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Transition not allowed, or the order changed at the same time",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(implementation = ProblemDetail.class)))
    @PatchMapping("/{orderId}/status")
    public OrderResponse updateStatus(@PathVariable String orderId,
                                      @Valid @RequestBody UpdateOrderStatusRequest request) {
        return OrderResponse.from(orderService.updateStatus(orderId, request.status()));
    }
}
