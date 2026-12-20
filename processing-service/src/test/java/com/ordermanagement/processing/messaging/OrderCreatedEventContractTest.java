package com.ordermanagement.processing.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.core.io.ClassPathResource;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/** The order-service is tested against the same file, so a renamed field fails here instead of in production. */
@JsonTest
class OrderCreatedEventContractTest {

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void readsTheAgreedJsonAndIgnoresNewFields() throws Exception {
        ObjectNode json = (ObjectNode) objectMapper.readTree(
                new ClassPathResource("order-created-event.json").getInputStream());
        json.put("addedLater", "ignored");

        OrderCreatedEvent event = objectMapper.readValue(json.toString(), OrderCreatedEvent.class);

        assertThat(event.orderId()).isEqualTo("3ef482fc-d104-4710-9c34-6a8b440ac13f");
        assertThat(event.customerName()).isEqualTo("Ana Souza");
        assertThat(event.customerEmail()).isEqualTo("ana@example.com");
        assertThat(event.totalAmount()).isEqualByComparingTo("379.90");
        assertThat(event.createdAt()).isEqualTo(Instant.parse("2026-10-21T17:51:43.946Z"));
        assertThat(event.items()).hasSize(2);
        OrderCreatedEvent.Item item = event.items().getFirst();
        assertThat(item.productId()).isEqualTo("SKU-1");
        assertThat(item.productName()).isEqualTo("Mechanical keyboard");
        assertThat(item.quantity()).isEqualTo(2);
        assertThat(item.unitPrice()).isEqualByComparingTo(new BigDecimal("150.00"));
    }
}
