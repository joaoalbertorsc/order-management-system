package com.ordermanagement.processing;

import com.fasterxml.jackson.databind.JsonNode;
import com.ordermanagement.processing.domain.Order;
import com.ordermanagement.processing.domain.OrderStatus;
import com.ordermanagement.processing.repository.OrderRepository;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/** The whole service against real Kafka and MongoDB: from the record on the topic to the stored document. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Testcontainers(disabledWithoutDocker = true)
class ProcessOrderIntegrationTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Container
    private static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.9.2");
    @Container
    private static final MongoDBContainer MONGO = new MongoDBContainer("mongo:7.0");

    @DynamicPropertySource
    static void connections(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.data.mongodb.uri", MONGO::getReplicaSetUrl);
    }

    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private MeterRegistry meterRegistry;
    @Autowired
    private TestRestTemplate http;

    @Test
    void storesAnOrderOnceAndServesIt() {
        String orderId = UUID.randomUUID().toString();
        send(orderId, event(orderId));

        Order stored = awaitOrder(orderId);
        assertThat(stored.getStatus()).isEqualTo(OrderStatus.CREATED);
        assertThat(stored.getTotalAmount()).isEqualByComparingTo("300.00");
        assertThat(stored.getItems().getFirst().unitPrice()).isEqualByComparingTo("150.00");
        assertThat(stored.getCreatedAt()).isEqualTo(Instant.parse("2026-10-21T12:00:00.123Z"));

        JsonNode updated = http.patchForObject("/orders/{id}/status",
                Map.of("status", "CONFIRMED"), JsonNode.class, orderId);
        assertThat(updated.get("status").asText()).isEqualTo("CONFIRMED");

        double duplicates = duplicates();
        send(orderId, event(orderId));
        await().atMost(TIMEOUT).until(() -> duplicates() > duplicates);
        // The second delivery must not undo the status change
        assertThat(awaitOrder(orderId).getStatus()).isEqualTo(OrderStatus.CONFIRMED);

        JsonNode confirmed = http.getForObject("/orders?status=CONFIRMED", JsonNode.class);
        assertThat(confirmed.get("content").findValuesAsText("id")).contains(orderId);
        assertThat(http.getForEntity("/actuator/health/readiness", String.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }

    @Test
    void movesUnusableRecordsToTheDeadLetterTopicAndGoesOn() {
        String invalidId = UUID.randomUUID().toString();
        String validId = UUID.randomUUID().toString();
        String malformed = "{not json";
        String withoutItems = event(invalidId).replaceAll("\"items\": \\[.*]", "\"items\": []");
        // Same key, so the same partition: the valid order is behind the two bad records
        send("same-partition", malformed);
        send("same-partition", withoutItems);
        send("same-partition", event(validId));

        awaitOrder(validId);
        assertThat(orderRepository.existsById(invalidId)).isFalse();
        List<String> deadLetters = deadLetters(2);
        assertThat(deadLetters.get(0)).isEqualTo(malformed);
        assertThat(deadLetters.get(1)).contains(invalidId);
    }

    @Test
    void rejectsAnUpdateBasedOnAnOldCopy() {
        String orderId = UUID.randomUUID().toString();
        orderRepository.insert(new Order(orderId, "Ana Souza", "ana@example.com", List.of(),
                new BigDecimal("10.00"), Instant.now()));
        Order first = orderRepository.findById(orderId).orElseThrow();
        Order second = orderRepository.findById(orderId).orElseThrow();

        first.changeStatus(OrderStatus.CONFIRMED, Instant.now());
        orderRepository.save(first);
        second.changeStatus(OrderStatus.CANCELLED, Instant.now());

        assertThatThrownBy(() -> orderRepository.save(second)).isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(orderRepository.findById(orderId).orElseThrow().getStatus()).isEqualTo(OrderStatus.CONFIRMED);
    }

    private Order awaitOrder(String orderId) {
        return await().atMost(TIMEOUT)
                .until(() -> orderRepository.findById(orderId).orElse(null), order -> order != null);
    }

    private double duplicates() {
        return meterRegistry.counter("orders.duplicates").count();
    }

    private static String event(String orderId) {
        return """
                {
                  "orderId": "%s",
                  "customerName": "Ana Souza",
                  "customerEmail": "ana@example.com",
                  "items": [ { "productId": "SKU-1", "productName": "Keyboard", "quantity": 2, "unitPrice": 150.00 } ],
                  "totalAmount": 300.00,
                  "createdAt": "2026-10-21T12:00:00.123Z"
                }
                """.formatted(orderId);
    }

    private static void send(String key, String value) {
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(
                Map.of("bootstrap.servers", KAFKA.getBootstrapServers()),
                new StringSerializer(), new StringSerializer())) {
            producer.send(new ProducerRecord<>("pedidos", key, value));
        }
    }

    private static List<String> deadLetters(int expected) {
        Map<String, Object> config = Map.of("bootstrap.servers", KAFKA.getBootstrapServers(),
                "group.id", "test", "auto.offset.reset", "earliest");
        List<String> values = new ArrayList<>();
        try (Consumer<String, String> consumer = new DefaultKafkaConsumerFactory<>(
                config, new StringDeserializer(), new StringDeserializer()).createConsumer()) {
            consumer.subscribe(List.of("pedidos.processing-service.DLT"));
            long deadline = System.nanoTime() + TIMEOUT.toNanos();
            while (values.size() < expected && System.nanoTime() < deadline) {
                consumer.poll(Duration.ofMillis(500)).forEach(record -> values.add(record.value()));
            }
        }
        assertThat(values).hasSize(expected);
        return values;
    }
}
