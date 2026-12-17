package com.ordermanagement.processing.config;

import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

@Configuration
public class TracingConfig {

    /** Leaves Prometheus scrapes and health checks out of the traces, so Zipkin only shows real work. */
    @Bean
    public ObservationPredicate skipActuatorRequests() {
        return (name, context) -> !(context instanceof ServerRequestObservationContext serverContext
                && serverContext.getCarrier().getRequestURI().startsWith("/actuator"));
    }
}
