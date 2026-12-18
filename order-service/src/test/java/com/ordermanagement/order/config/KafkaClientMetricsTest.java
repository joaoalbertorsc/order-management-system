package com.ordermanagement.order.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.kafka.clients.producer.Producer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class KafkaClientMetricsTest {

    @Test
    void producerReportsItsClientMetrics() {
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

        // Creating a producer does not wait for a broker
        Producer<?, ?> producer = new KafkaProducerConfig()
                .orderProducerFactory(new KafkaProperties(), new ObjectMapper(), meterRegistry).createProducer();
        try {
            assertThat(meterRegistry.getMeters())
                    .anyMatch(meter -> meter.getId().getName().startsWith("kafka.producer."));
        } finally {
            producer.close(Duration.ZERO);
        }
    }
}
