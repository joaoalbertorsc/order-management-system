# Create order sequence (order-service)

## Accepted order

A request without an `Idempotency-Key`.

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant I as OrderRateLimitInterceptor
    participant C as OrderController
    participant S as OrderService
    participant R as OrderValidationRule beans
    participant B as CircuitBreakingOrderEventPublisher
    participant P as KafkaOrderEventPublisher
    participant K as Kafka topic pedidos

    Client->>I: POST /orders (JSON)
    I->>I: take one permit (50 per second)
    I->>C: continue
    C->>C: read and validate the body (@Valid)
    C->>S: createOrder(customer, items)
    S->>S: Order.create (UUID, total, createdAt)
    S->>R: validate(order), one rule at a time
    R-->>S: ok
    S->>B: publishOrderCreated(order)
    B->>P: circuit closed, so call the delegate
    P->>K: send(pedidos, key = orderId, OrderCreatedEvent)
    K-->>P: RecordMetadata (partition, offset)
    P->>P: orders.published + 1
    P-->>B: ok
    B-->>S: ok
    S-->>C: order
    C-->>Client: 202 Accepted + OrderResponse
```

## Refused order

Each step can stop the request. The exception goes to `GlobalExceptionHandler`, which turns it into the response. Nothing after the failed step runs.

| Order | Step | Exception | Response |
|---|---|---|---|
| 1 | Rate limit | `TooManyOrdersException` | `429` + `Retry-After: 1` |
| 2 | Read the body | `HttpMessageNotReadableException` | `400` |
| 3 | Validate the fields | `MethodArgumentNotValidException` | `400` + errors per field |
| 4 | Check the `Idempotency-Key` length | `ResponseStatusException` | `400` |
| 5 | Compare with the order stored for the key | `IdempotencyKeyReusedException` | `422` |
| 6 | Business rules | `InvalidOrderException` | `422` |
| 7 | Circuit breaker | `PublishingSuspendedException` | `503` + `Retry-After: 10` |
| 8 | Publish to Kafka | `OrderPublishingException` | `503` |

## With an `Idempotency-Key`

The lookup happens in `OrderService`, before the business rules and the publisher.

```mermaid
sequenceDiagram
    autonumber
    participant C as OrderController
    participant S as OrderService
    participant M as Caffeine cache
    participant V as Rules and publisher

    C->>C: key has 1 to 255 characters
    C->>S: createOrder(customer, items, key)
    S->>M: get(key)
    alt key not in memory
        S->>S: Order.create (id derived from the key and the order)
        S->>V: validate and publish
        V-->>S: ok
        S->>M: store the request and the order
        S-->>C: order, replayed = false
    else key in memory, same customer and items
        M-->>S: original order
        S-->>C: order, replayed = true
    else key in memory, different customer or items
        M-->>S: original order
        S-->>C: IdempotencyKeyReusedException (422)
    end
```

- The `replayed` value becomes the `Idempotent-Replayed` response header.
- If a rule rejects the order or the publish fails, nothing is stored, so the key can be used again.
- A second request with the same key waits while the first one is being processed.

## When Kafka fails

```mermaid
sequenceDiagram
    autonumber
    participant S as OrderService
    participant B as CircuitBreakingOrderEventPublisher
    participant P as KafkaOrderEventPublisher
    participant K as Kafka topic pedidos

    S->>B: publishOrderCreated(order)
    alt circuit closed, or half-open with a trial available
        B->>P: publishOrderCreated(order)
        P-xK: send error or no ack in time
        P->>P: orders.publish.failures + 1
        P-->>B: OrderPublishingException
        B->>B: record the failure
        B-->>S: OrderPublishingException (503)
    else circuit open, or no trial left
        B-->>S: PublishingSuspendedException (503 + Retry-After 10)
    end
```

### Circuit breaker states

```mermaid
stateDiagram-v2
    [*] --> CLOSED
    CLOSED --> OPEN: half or more of the last 10 publishes failed (at least 5 made)
    OPEN --> HALF_OPEN: after 10 s
    HALF_OPEN --> CLOSED: fewer than half of the 3 trials failed
    HALF_OPEN --> OPEN: half of the 3 trials or more failed
```
