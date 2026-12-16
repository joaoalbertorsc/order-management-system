package com.ordermanagement.processing.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.kafka.clients.consumer.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;

import static org.assertj.core.api.Assertions.assertThat;

class KafkaClientMetricsTest {

    @Test
    void consumersReportTheirClientMetrics() {
        KafkaProperties properties = new KafkaProperties();
        properties.getConsumer().setGroupId("processing-service");
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

        // Creating a consumer does not connect to a broker
        try (Consumer<?, ?> consumer = new KafkaConsumerConfig()
                .orderConsumerFactory(properties, new ObjectMapper(), meterRegistry).createConsumer()) {
            assertThat(meterRegistry.getMeters())
                    .anyMatch(meter -> meter.getId().getName().startsWith("kafka.consumer."));
        }
    }
}
