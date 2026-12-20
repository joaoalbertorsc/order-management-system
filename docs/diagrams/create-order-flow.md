# Create order flow

A new order, from the HTTP request until it is stored and printed.

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant OS as order-service
    participant K as Kafka topic pedidos
    participant PS as processing-service
    participant DB as MongoDB
    participant PR as print-service

    Client->>OS: POST /orders
    OS->>OS: rate limit
    OS->>OS: Bean Validation (fields)
    OS->>OS: Idempotency-Key lookup, if the header was sent
    OS->>OS: build order (id, total, createdAt)
    OS->>OS: business rules (unique products, max total)
    OS->>K: send OrderCreatedEvent through the circuit breaker, key = orderId
    K-->>OS: ack (partition, offset)
    OS-->>Client: 202 Accepted + order

    par consumer group processing-service
        K->>PS: OrderCreatedEvent
        PS->>PS: validate event
        PS->>DB: insert order, status CREATED
        DB-->>PS: ok
        PS->>K: commit offset
    and consumer group print-service
        K->>PR: OrderCreatedEvent
        PR->>PR: format receipt and log it to the console
        PR->>K: commit offset
    end
```

Order publishing and order storage are decoupled. When the client gets `202`, the order is durably in Kafka. If a consumer is down at that moment, it catches up from its last committed offset when it comes back.

## When the order is not accepted

The checks run in this order, and the first one that fails ends the request.

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant OS as order-service
    participant K as Kafka topic pedidos

    Client->>OS: POST /orders
    alt over the rate limit
        OS-->>Client: 429 Too Many Requests + Retry-After 1
    else invalid fields, JSON or Idempotency-Key
        OS-->>Client: 400 Bad Request
    else Idempotency-Key used before for a different order
        OS-->>Client: 422 Unprocessable Entity
    else business rule broken
        OS-->>Client: 422 Unprocessable Entity
    else circuit breaker open
        OS-->>Client: 503 Service Unavailable + Retry-After 10
    else Kafka unavailable
        OS-xK: send fails or times out
        OS-->>Client: 503 Service Unavailable
    end
```

A retry with the same `Idempotency-Key` and the same order is not an error: the client gets `202` with the original order and nothing is published. The exception behind each answer is in the [order-service sequence](../../order-service/docs/diagrams/create-order-sequence.md).

## When a consumer cannot handle the order

```mermaid
sequenceDiagram
    autonumber
    participant K as Kafka topic pedidos
    participant PS as processing-service
    participant DB as MongoDB
    participant DLT as pedidos.processing-service.DLT

    K->>PS: OrderCreatedEvent
    alt malformed JSON or missing data
        PS->>DLT: move the record, no retry
    else same order delivered twice
        PS->>DB: insert
        DB-->>PS: duplicate key
        PS->>PS: ignore, count orders.duplicates
    else MongoDB down
        loop exponential backoff, up to 5 min
            PS-xDB: insert fails
        end
        opt still failing
            PS->>DLT: move the record
        end
    end
    PS->>K: commit offset
```

The print-service works the same way with its own topic, `pedidos.print-service.DLT`, but retries only twice, 1 second apart. It keeps no state, so an order delivered twice is printed twice.
