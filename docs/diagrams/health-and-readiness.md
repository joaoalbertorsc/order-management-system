# Health and readiness

How Docker decides whether a service is healthy, and what happens when Kafka or MongoDB goes down and comes back.

## What each probe checks

Docker calls `/actuator/health/readiness` inside each service container. A service is ready only while what its API needs is reachable.

```mermaid
flowchart LR
    docker["Docker health check"]

    subgraph readiness["/actuator/health/readiness"]
        orderReady["order-service"]
        processingReady["processing-service"]
        printReady["print-service"]
    end

    kafka[["Kafka"]]
    mongo[("MongoDB")]
    own["Application state only<br/>(started and accepting requests)"]

    docker -- "every 15 s" --> orderReady
    docker -- "every 15 s" --> processingReady
    docker -- "every 15 s" --> printReady
    orderReady -- "must be reachable" --> kafka
    processingReady -- "must be reachable" --> mongo
    printReady --> own
```

| Service | Needs Kafka for | Needs MongoDB for | Readiness includes | Why |
|---|---|---|---|---|
| order-service | Publishing orders | - | Kafka | Without Kafka it cannot accept any order |
| processing-service | Receiving new orders | Storing, listing and updating orders | MongoDB | Without Kafka it can still list and update orders |
| print-service | Receiving orders | - | Nothing external | It has no business API to take out of service |

The other health endpoints answer different questions:

- `/actuator/health/liveness` ignores Kafka and MongoDB in every service, because restarting a service would not bring them back. Docker Compose does not use it.
- `/actuator/health` covers every dependency. While Kafka is down it fails in all three services, even in the two that are still ready.

## Container health

```mermaid
stateDiagram-v2
    [*] --> starting: container starts
    starting --> healthy: first check that passes
    starting --> unhealthy: 3 failures in a row after the start period
    healthy --> unhealthy: 3 failures in a row (about 45 s)
    unhealthy --> healthy: next check that passes
```

| Setting | order-service, processing-service | print-service |
|---|---|---|
| Interval | 15 s | 15 s |
| Timeout | 5 s | 5 s |
| Failures in a row before `unhealthy` | 3 | 10 |
| Start period (failures don't count) | 60 s | 30 s |

`unhealthy` is only a status, shown by `docker compose ps`. Docker does not restart the container or stop sending it requests. `restart: unless-stopped` acts only when the process exits.

## Kafka goes down and returns

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant D as Docker
    participant OS as order-service
    participant K as Kafka
    participant CO as processing-service and print-service

    Note over K: Kafka stops
    Client->>OS: POST /orders
    OS-xK: send fails or times out
    OS-->>Client: 503, after up to about 10 s
    Note over OS: after enough failures the circuit breaker opens
    Client->>OS: POST /orders
    OS-->>Client: 503 + Retry-After 10, at once
    D->>OS: readiness
    OS-->>D: not ready, unhealthy after 3 failures
    D->>CO: readiness
    CO-->>D: ready, both stay healthy

    Note over K: Kafka returns
    D->>OS: readiness
    OS-->>D: ready, healthy again
    CO->>K: reconnect, continue from the last committed offset
    Client->>OS: POST /orders
    OS->>K: trial publish
    K-->>OS: ack
    OS-->>Client: 202, the circuit closes after the trial publishes succeed
```

While Kafka is down, the processing-service still lists and updates orders. Orders refused with `503` are not stored anywhere, so the client has to send them again, ideally with an [`Idempotency-Key`](../../order-service/docs/README.md#safe-retries-with-idempotency-key).

The health check and the [circuit breaker](../../order-service/docs/README.md#circuit-breaker) are independent. The service can be healthy while the circuit is still open or half-open, because only real orders serve as trial publishes.

## MongoDB goes down and returns

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant D as Docker
    participant PS as processing-service
    participant DB as MongoDB
    participant K as Kafka

    Note over DB: MongoDB stops
    Client->>PS: GET /orders
    PS-xDB: no server found within 3 s
    PS-->>Client: 503 + Retry-After 5
    D->>PS: readiness
    PS-->>D: not ready, unhealthy after 3 failures
    K->>PS: OrderCreatedEvent
    loop exponential backoff, up to 5 min per order
        PS-xDB: insert fails
    end
    Note over PS,K: later orders wait in Kafka

    Note over DB: MongoDB returns
    D->>PS: readiness
    PS-->>D: ready, healthy again
    PS->>DB: next retry inserts the order
    PS->>K: commit offset, continue with the waiting orders
```

- The order-service and the print-service are not affected: orders are still accepted and printed.
- The next retry comes at most 30 seconds after MongoDB returns.
- If the outage lasts longer than the 5 minutes of retries, the order being retried moves to `pedidos.processing-service.DLT` and the next one gets its own 5 minutes.
- If MongoDB is unreachable while the processing-service is starting, it cannot create its indexes and exits. Docker starts it again until it succeeds.
