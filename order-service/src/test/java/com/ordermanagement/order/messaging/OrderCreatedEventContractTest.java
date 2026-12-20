package com.ordermanagement.order.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ordermanagement.order.domain.Customer;
import com.ordermanagement.order.domain.Order;
import com.ordermanagement.order.domain.OrderItem;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.core.io.ClassPathResource;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

/** The consumers are tested against the same file, so a renamed field fails here instead of in production. */
@JsonTest
class OrderCreatedEventContractTest {

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void writesTheAgreedJson() throws Exception {
        Order order = Order.create("3ef482fc-d104-4710-9c34-6a8b440ac13f",
                new Customer("Ana Souza", "ana@example.com"),
                List.of(new OrderItem("SKU-1", "Mechanical keyboard", 2, new BigDecimal("150.00")),
                        new OrderItem("SKU-2", "Mouse", 1, new BigDecimal("79.90"))),
                Instant.parse("2026-10-21T17:51:43.946Z"));

        String json = objectMapper.writeValueAsString(OrderCreatedEvent.from(order));

        String contract = new ClassPathResource("order-created-event.json").getContentAsString(StandardCharsets.UTF_8);
        JSONAssert.assertEquals(contract, json, true);
    }
}
