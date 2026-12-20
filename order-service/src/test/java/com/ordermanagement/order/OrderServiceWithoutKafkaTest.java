package com.ordermanagement.order;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.annotation.DirtiesContext;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/** The whole service, started while Kafka is unreachable. Tracing is on, as in production. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "spring.kafka.bootstrap-servers=localhost:1",
        "management.zipkin.tracing.export.enabled=false"
})
@AutoConfigureObservability
@DirtiesContext
class OrderServiceWithoutKafkaTest {

    private static final String ORDER = """
            {
              "customerName": "Ana Souza",
              "customerEmail": "ana@example.com",
              "items": [ { "productId": "SKU-1", "productName": "Keyboard", "quantity": 1, "unitPrice": 10.00 } ]
            }
            """;

    @Autowired
    private TestRestTemplate http;

    @Test
    void refusesOrdersInTimeThenOpensTheCircuitAndReportsNotReady() {
        assertThat(get("/actuator/health/liveness").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(get("/actuator/health/readiness").getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);

        // Five simultaneous orders must not queue behind each other: each one fails within its own timeouts
        List<ResponseEntity<String>> refused = assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            List<CompletableFuture<ResponseEntity<String>>> requests = IntStream.range(0, 5)
                    .mapToObj(i -> CompletableFuture.supplyAsync(this::postOrder, command -> new Thread(command).start()))
                    .toList();
            return requests.stream().map(CompletableFuture::join).toList();
        });
        assertThat(refused).allSatisfy(response ->
                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));

        ResponseEntity<String> suspended = assertTimeoutPreemptively(Duration.ofSeconds(2), this::postOrder);
        assertThat(suspended.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(suspended.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("10");
    }

    private ResponseEntity<String> get(String path) {
        return http.getForEntity(path, String.class);
    }

    private ResponseEntity<String> postOrder() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.postForEntity("/orders", new HttpEntity<>(ORDER, headers), String.class);
    }
}
