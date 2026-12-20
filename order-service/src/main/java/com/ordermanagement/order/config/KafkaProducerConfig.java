package com.ordermanagement.order.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ordermanagement.order.messaging.OrderCreatedEvent;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.MicrometerProducerListener;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.support.serializer.JsonSerializer;

/**
 * Kafka producer setup: orders are published as JSON, keyed by order id, to the orders topic.
 */
@Configuration
public class KafkaProducerConfig {

    @Bean
    public ProducerFactory<String, OrderCreatedEvent> orderProducerFactory(KafkaProperties kafkaProperties,
                                                                           ObjectMapper objectMapper,
                                                                           MeterRegistry meterRegistry) {
        // Reusing Spring's ObjectMapper writes dates as ISO-8601 strings, readable by any consumer
        JsonSerializer<OrderCreatedEvent> valueSerializer = new JsonSerializer<>(objectMapper);
        // Consumers bind the payload to their own classes, so Java type headers would only leak our class names
        valueSerializer.setAddTypeInfo(false);

        DefaultKafkaProducerFactory<String, OrderCreatedEvent> factory = new DefaultKafkaProducerFactory<>(
                kafkaProperties.buildProducerProperties(null), new StringSerializer(), valueSerializer);
        // Spring Boot only adds client metrics to the factories it creates itself
        factory.addListener(new MicrometerProducerListener<>(meterRegistry));
        return factory;
    }

    @Bean
    public KafkaTemplate<String, OrderCreatedEvent> orderKafkaTemplate(
            ProducerFactory<String, OrderCreatedEvent> orderProducerFactory) {
        KafkaTemplate<String, OrderCreatedEvent> template = new KafkaTemplate<>(orderProducerFactory) {

            /**
             * Only used to name Kafka in the traces. The default asks the broker before the first send, one order
             * at a time and outside the send timeouts, so orders would hang for minutes while Kafka is down.
             */
            @Override
            protected String clusterId() {
                return null;
            }
        };
        // Adds the trace headers to each record, so the consumers continue the request's trace
        template.setObservationEnabled(true);
        return template;
    }

    /** Creates the orders topic on startup if it does not exist yet. */
    @Bean
    public NewTopic ordersTopic(KafkaAppProperties properties) {
        KafkaAppProperties.OrdersTopic topic = properties.ordersTopic();
        return TopicBuilder.name(topic.name())
                .partitions(topic.partitions())
                .replicas(topic.replicationFactor())
                .build();
    }
}
