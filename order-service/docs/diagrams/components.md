# order-service components

How a `POST /orders` request flows through the classes. The service layer depends only on interfaces (`OrderValidationRule`, `OrderEventPublisher`), so the HTTP and Kafka details stay at the edges.

```mermaid
flowchart LR
    client([Client])

    subgraph api[api]
        interceptor[OrderRateLimitInterceptor]
        controller[OrderController]
        dto["CreateOrderRequest<br/>OrderResponse"]
        handler[GlobalExceptionHandler]
    end

    subgraph service[service]
        orderService[OrderService]
        keys[("Caffeine cache<br/>Idempotency-Key to order")]
    end

    subgraph validation[validation]
        ruleIf{{"OrderValidationRule<br/>(interface)"}}
        unique[UniqueProductRule]
        max[MaxTotalAmountRule]
    end

    subgraph domain[domain]
        order["Order / OrderItem / Customer"]
    end

    publisherIf{{"OrderEventPublisher<br/>(interface)"}}

    client -- "JSON" --> interceptor
    interceptor -- "within the limit" --> controller
    controller -- "validates with @Valid" --> dto
    controller --> orderService
    orderService -- "look up and store" --> keys
    orderService -- "Order.create(...)" --> order
    orderService --> ruleIf
    unique -. implements .-> ruleIf
    max -. implements .-> ruleIf
    orderService --> publisherIf
    interceptor -. "exceptions" .-> handler
    controller -. "exceptions" .-> handler
    handler -- "400 / 422 / 429 / 503 / 500" --> client
```

Behind `OrderEventPublisher` there are two implementations, one wrapping the other:

```mermaid
flowchart LR
    orderService[OrderService]
    kafka[["Kafka topic pedidos"]]

    subgraph messaging[messaging]
        publisherIf{{"OrderEventPublisher<br/>(interface)"}}
        breaker["CircuitBreakingOrderEventPublisher<br/>(primary bean)"]
        kafkaPublisher[KafkaOrderEventPublisher]
        event[OrderCreatedEvent]
    end

    orderService --> publisherIf
    breaker -. implements .-> publisherIf
    kafkaPublisher -. implements .-> publisherIf
    breaker -- "calls while the circuit allows it" --> kafkaPublisher
    kafkaPublisher -- "maps to" --> event
    kafkaPublisher -- "KafkaTemplate.send" --> kafka
```

| Layer | Responsibility | Knows about |
|---|---|---|
| `api` | Limits the request rate, turns HTTP into calls and exceptions into HTTP | Spring MVC, DTOs, Resilience4j rate limiter |
| `service` | The "create order" use case and the memory of idempotency keys | Domain, the two interfaces, Caffeine |
| `validation` | One business rule per class | Domain |
| `messaging` | Turns a domain order into a Kafka message, and stops calling Kafka while it keeps failing | Kafka, the event contract, Resilience4j circuit breaker |
| `domain` | Order data and the total calculation | Nothing else |

Outside the request flow, `config` wires these classes together (Kafka producer and topic, interceptor registration, OpenAPI, tracing, typed properties), and `KafkaHealthIndicator` feeds `/actuator/health` and the readiness probe.
