# Consume order sequence (processing-service)

## Records that can be read

```mermaid
sequenceDiagram
    autonumber
    participant K as Kafka topic pedidos
    participant L as OrderCreatedListener
    participant S as OrderProcessingService
    participant V as OrderEventValidator
    participant DB as MongoDB

    K->>L: OrderCreatedEvent (key = orderId)
    L->>S: process(event)
    S->>V: validate(event)
    V-->>S: ok
    S->>DB: insert Order (status CREATED, _id = orderId)
    alt inserted
        DB-->>S: ok
        S->>S: orders.stored + 1
    else _id already exists
        DB-->>S: duplicate key
        S->>S: ignore, orders.duplicates + 1
    end
    S-->>L: done
    L->>K: commit offset
```

## Records that fail

```mermaid
sequenceDiagram
    autonumber
    participant K as Kafka topic pedidos
    participant S as Listener and service
    participant E as DefaultErrorHandler
    participant DLT as pedidos.processing-service.DLT

    alt not valid JSON
        K->>E: DeserializationException
        E->>DLT: original bytes, no retry
    else required data missing
        K->>S: OrderCreatedEvent
        S-->>E: InvalidOrderEventException
        E->>DLT: event as JSON, no retry
    else MongoDB unavailable or another error
        K->>S: OrderCreatedEvent
        S-->>E: exception
        loop after 1 s, 2 s, 4 s... at most 30 s, for up to 5 min
            E->>S: deliver the record again
        end
        opt still failing
            E->>DLT: event as JSON
        end
    end
    E->>K: commit offset
```

The offset is committed only after a record is handled (stored, ignored as duplicate, or moved to the dead letter topic). If the service crashes halfway, Kafka redelivers the record on restart, and the duplicate check keeps that redelivery harmless.
