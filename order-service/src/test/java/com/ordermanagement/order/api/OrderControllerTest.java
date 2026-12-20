package com.ordermanagement.order.api;

import com.ordermanagement.order.domain.Customer;
import com.ordermanagement.order.domain.Order;
import com.ordermanagement.order.domain.OrderItem;
import com.ordermanagement.order.exception.IdempotencyKeyReusedException;
import com.ordermanagement.order.exception.InvalidOrderException;
import com.ordermanagement.order.exception.OrderPublishingException;
import com.ordermanagement.order.exception.PublishingSuspendedException;
import com.ordermanagement.order.service.OrderCreation;
import com.ordermanagement.order.service.OrderService;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(OrderController.class)
class OrderControllerTest {

    private static final String VALID_ORDER = """
            {
              "customerName": "Ana Souza",
              "customerEmail": "ana@example.com",
              "items": [
                { "productId": "SKU-1", "productName": "Keyboard", "quantity": 2, "unitPrice": 150.00 }
              ]
            }
            """;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private OrderService orderService;

    @Test
    void returns202WithTheCreatedOrder() throws Exception {
        Order order = Order.create(
                new Customer("Ana Souza", "ana@example.com"),
                List.of(new OrderItem("SKU-1", "Keyboard", 2, new BigDecimal("150.00"))),
                Instant.parse("2026-10-21T12:00:00Z"));
        when(orderService.createOrder(any(), anyList())).thenReturn(order);

        mockMvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(VALID_ORDER))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(order.id()))
                .andExpect(jsonPath("$.totalAmount").value(300.00))
                .andExpect(jsonPath("$.items[0].subtotal").value(300.00))
                .andExpect(jsonPath("$.createdAt").value("2026-10-21T12:00:00Z"));
    }

    @Test
    void returns400WithFieldErrorsForAnInvalidPayload() throws Exception {
        String invalidOrder = """
                {
                  "customerName": "",
                  "customerEmail": "not-an-email",
                  "items": [ { "productId": "SKU-1", "productName": "Keyboard", "quantity": 0, "unitPrice": 10 } ]
                }
                """;

        mockMvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(invalidOrder))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Invalid request"))
                .andExpect(jsonPath("$.errors.customerName").exists())
                .andExpect(jsonPath("$.errors.customerEmail").exists())
                .andExpect(jsonPath("$['errors']['items[0].quantity']").exists());
    }

    @Test
    void returns400ForMalformedJson() throws Exception {
        mockMvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content("{ not json"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void returns422WhenABusinessRuleRejectsTheOrder() throws Exception {
        when(orderService.createOrder(any(), anyList())).thenThrow(new InvalidOrderException("Too expensive"));

        mockMvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(VALID_ORDER))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.title").value("Invalid order"))
                .andExpect(jsonPath("$.detail").value("Too expensive"));
    }

    @Test
    void returns503WhenKafkaIsUnavailable() throws Exception {
        when(orderService.createOrder(any(), anyList()))
                .thenThrow(new OrderPublishingException("order-1", new RuntimeException("broker down")));

        mockMvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(VALID_ORDER))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.title").value("Messaging unavailable"))
                .andExpect(jsonPath("$.orderId").value("order-1"));
    }

    @Test
    void returns503WithRetryAfterWhileTheCircuitBreakerIsOpen() throws Exception {
        when(orderService.createOrder(any(), anyList()))
                .thenThrow(new PublishingSuspendedException("order-1", Duration.ofSeconds(10),
                        new RuntimeException("circuit open")));

        mockMvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(VALID_ORDER))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "10"))
                .andExpect(jsonPath("$.title").value("Messaging unavailable"))
                .andExpect(jsonPath("$.orderId").value("order-1"));
    }

    @Test
    void replaysTheOrderForARetryWithTheSameIdempotencyKey() throws Exception {
        Order order = Order.create(
                new Customer("Ana Souza", "ana@example.com"),
                List.of(new OrderItem("SKU-1", "Keyboard", 2, new BigDecimal("150.00"))),
                Instant.parse("2026-10-21T12:00:00Z"));
        when(orderService.createOrder(any(), anyList(), eq("key-1"))).thenReturn(new OrderCreation(order, true));

        mockMvc.perform(post("/orders").header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON).content(VALID_ORDER))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(order.id()));
    }

    @Test
    void returns422WhenTheIdempotencyKeyWasUsedForAnotherOrder() throws Exception {
        when(orderService.createOrder(any(), anyList(), eq("key-1")))
                .thenThrow(new IdempotencyKeyReusedException("key-1"));

        mockMvc.perform(post("/orders").header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON).content(VALID_ORDER))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.title").value("Idempotency-Key reused"));
    }

    @Test
    void returns400ForABlankIdempotencyKey() throws Exception {
        mockMvc.perform(post("/orders").header("Idempotency-Key", " ")
                        .contentType(MediaType.APPLICATION_JSON).content(VALID_ORDER))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(orderService);
    }

    @Test
    void returns400ForANameMadeOfUnicodeSpaces() throws Exception {
        mockMvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_ORDER.replace("Ana Souza", "\u3000\u3000")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.customerName").exists());
        verifyNoInteractions(orderService);
    }

    @Test
    void returns400ForATooLongIdempotencyKey() throws Exception {
        mockMvc.perform(post("/orders").header("Idempotency-Key", "k".repeat(256))
                        .contentType(MediaType.APPLICATION_JSON).content(VALID_ORDER))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(orderService);
    }

    /** Resilience4j's auto-configuration is not part of the web slice. */
    @TestConfiguration
    static class RateLimiting {

        @Bean
        RateLimiterRegistry rateLimiterRegistry() {
            return RateLimiterRegistry.ofDefaults();
        }
    }
}
