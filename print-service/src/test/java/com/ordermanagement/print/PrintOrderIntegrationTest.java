package com.ordermanagement.print;

import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** The whole service against a real Kafka: from the record on the topic to the receipt on the console. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Testcontainers(disabledWithoutDocker = true)
@ExtendWith(OutputCaptureExtension.class)
class PrintOrderIntegrationTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Container
    private static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.9.2");

    @DynamicPropertySource
    static void kafkaProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired
    private MeterRegistry meterRegistry;
    @Autowired
    private TestRestTemplate http;

    @Test
    void skipsAMalformedRecordAndPrintsTheNextOrder(CapturedOutput output) throws Exception {
        send("{not json");
        send(new ClassPathResource("order-created-event.json").getContentAsString(StandardCharsets.UTF_8));

        await().atMost(TIMEOUT).until(() -> meterRegistry.counter("orders.printed").count() == 1);
        assertThat(output).contains(
                "  Customer   : Ana Souza <ana@example.com>\n",
                "    2 x Mechanical keyboard (SKU-1) @ 150.00 = 300.00\n");
        assertThat(firstDeadLetter()).isEqualTo("{not json");
        assertThat(http.getForEntity("/actuator/health", String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private static void send(String value) {
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(
                Map.of("bootstrap.servers", KAFKA.getBootstrapServers()),
                new StringSerializer(), new StringSerializer())) {
            producer.send(new ProducerRecord<>("pedidos", "same-partition", value));
        }
    }

    private static String firstDeadLetter() {
        Map<String, Object> config = Map.of("bootstrap.servers", KAFKA.getBootstrapServers(),
                "group.id", "test", "auto.offset.reset", "earliest");
        List<String> values = new ArrayList<>();
        try (Consumer<String, String> consumer = new DefaultKafkaConsumerFactory<>(
                config, new StringDeserializer(), new StringDeserializer()).createConsumer()) {
            consumer.subscribe(List.of("pedidos.print-service.DLT"));
            long deadline = System.nanoTime() + TIMEOUT.toNanos();
            while (values.isEmpty() && System.nanoTime() < deadline) {
                consumer.poll(Duration.ofMillis(500)).forEach(record -> values.add(record.value()));
            }
        }
        assertThat(values).isNotEmpty();
        return values.getFirst();
    }
}
