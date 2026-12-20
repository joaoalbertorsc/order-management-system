package com.ordermanagement.order;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** From the HTTP request to the record on a real Kafka topic. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Testcontainers(disabledWithoutDocker = true)
class PublishOrderIntegrationTest {

    @Container
    private static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.9.2");

    @DynamicPropertySource
    static void kafkaProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired
    private TestRestTemplate http;
    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void publishesOneEventForAnOrderAndItsRetry() throws Exception {
        ResponseEntity<JsonNode> created = postOrder("10.00");
        // Same order with the price written differently
        ResponseEntity<JsonNode> retry = postOrder("10");

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(retry.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(retry.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        String orderId = created.getBody().get("id").asText();
        assertThat(retry.getBody().get("id").asText()).isEqualTo(orderId);

        List<ConsumerRecord<String, String>> records = recordsOf("pedidos");
        assertThat(records).hasSize(1);
        assertThat(records.getFirst().key()).isEqualTo(orderId);
        JsonNode event = objectMapper.readTree(records.getFirst().value());
        assertThat(event.get("orderId").asText()).isEqualTo(orderId);
        assertThat(event.get("totalAmount").decimalValue()).isEqualByComparingTo("20.00");

        assertThat(http.getForEntity("/actuator/health/readiness", String.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }

    private ResponseEntity<JsonNode> postOrder(String unitPrice) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Idempotency-Key", "key-1");
        String order = """
                {
                  "customerName": "Ana Souza",
                  "customerEmail": "ana@example.com",
                  "items": [ { "productId": "SKU-1", "productName": "Keyboard", "quantity": 2, "unitPrice": %s } ]
                }
                """.formatted(unitPrice);
        return http.postForEntity("/orders", new HttpEntity<>(order, headers), JsonNode.class);
    }

    private static List<ConsumerRecord<String, String>> recordsOf(String topic) {
        Map<String, Object> config = Map.of("bootstrap.servers", KAFKA.getBootstrapServers(),
                "group.id", "test", "auto.offset.reset", "earliest");
        List<ConsumerRecord<String, String>> records = new ArrayList<>();
        try (Consumer<String, String> consumer = new DefaultKafkaConsumerFactory<>(
                config, new StringDeserializer(), new StringDeserializer()).createConsumer()) {
            consumer.subscribe(List.of(topic));
            long deadline = System.nanoTime() + Duration.ofSeconds(8).toNanos();
            // Reads until the deadline, so an unwanted second record would be seen too
            while (System.nanoTime() < deadline) {
                consumer.poll(Duration.ofMillis(500)).forEach(records::add);
            }
        }
        return records;
    }
}
