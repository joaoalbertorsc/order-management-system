# Print order sequence (print-service)

```mermaid
sequenceDiagram
    autonumber
    participant K as Kafka topic pedidos
    participant L as OrderCreatedListener
    participant P as ConsoleOrderPrinter
    participant F as OrderReceiptFormatter
    participant C as Console

    K->>L: OrderCreatedEvent (group print-service)
    L->>L: log "Received order" with partition and offset
    L->>P: print(event)
    P->>F: format(event)
    F-->>P: receipt text (missing fields shown as -)
    P->>C: log.info(receipt)
    P->>P: orders.printed + 1
    L->>K: commit offset
```

## Records that fail

```mermaid
sequenceDiagram
    autonumber
    participant K as Kafka topic pedidos
    participant L as OrderCreatedListener
    participant E as DefaultErrorHandler
    participant DLT as pedidos.print-service.DLT

    alt not valid JSON
        K->>E: DeserializationException
        E->>DLT: original bytes, no retry
    else error while printing
        K->>L: OrderCreatedEvent
        L-->>E: exception
        loop twice, 1 s apart
            E->>L: deliver the record again
        end
        opt still failing
            E->>DLT: event as JSON
        end
    end
    E->>K: commit offset
```

This flow runs in parallel with the processing-service and independently of it. If MongoDB is down, receipts are still printed.
