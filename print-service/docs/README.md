# print-service

**Context.** A second part of the business needs every order too, for a different purpose, without the order-service or the processing-service knowing about it.

**Action.** This service is the second consumer of the `pedidos` topic, in its own consumer group. It prints every order it receives to the console as a receipt. It stores nothing and exposes no business API, only the Actuator endpoints.

**Result.** Every order is printed independently of whether it was stored, which shows that a new consumer can be added without changing the other services.

- **Port:** 8083 (Actuator only)
- **Consumes:** `pedidos`, consumer group `print-service`
- **Depends on:** Kafka

Diagrams:

- [Components](diagrams/components.md)
- [Print order sequence](diagrams/print-order-sequence.md): printing, retries and the dead letter topic
- [Health and readiness](../../docs/diagrams/health-and-readiness.md) (whole system): what happens when Kafka goes down

## Output

Run from the IDE or Maven, each order shows up in the console like this:

```
2026-10-21T17:51:44.229Z  INFO 21480 --- [print-service] [ntainer#0-0-C-1] [6a1f0c2e9b7d4e3f8a5c1b0d2e4f6a78-3c5d7e9f1a2b4c6d] c.o.p.messaging.OrderCreatedListener     : Received order 3ef482fc-d104-4710-9c34-6a8b440ac13f (partition=1, offset=0)
2026-10-21T17:51:44.231Z  INFO 21480 --- [print-service] [ntainer#0-0-C-1] [6a1f0c2e9b7d4e3f8a5c1b0d2e4f6a78-3c5d7e9f1a2b4c6d] c.o.print.printer.ConsoleOrderPrinter    : Processing order 3ef482fc-d104-4710-9c34-6a8b440ac13f
============================================================
  NEW ORDER RECEIVED
============================================================
  Order      : 3ef482fc-d104-4710-9c34-6a8b440ac13f
  Customer   : Ana Souza <ana@example.com>
  Created at : 2026-10-21T17:51:43.946Z
  Items      :
    2 x Mechanical keyboard (SKU-1) @ 150.00 = 300.00
    1 x Mouse (SKU-2) @ 79.90 = 79.90
  Total      : 379.90
============================================================
```

The text in the last brackets is the trace and span ID. The receipt goes through the application logger rather than `System.out`, so it carries a timestamp and the trace ID, and ends up wherever the logs are collected. The line before it has the Kafka partition and offset.

Docker Compose leaves this service's logs as plain text, unlike the other two services, whose logs are JSON. In JSON the receipt would become one line with escaped line breaks. To follow the receipts:

```bash
docker compose logs -f print-service
```

## How it works

- Its consumer group is `print-service`, different from the processing-service's. Kafka therefore delivers **every** order to both services, independently.
- `OrderCreatedListener` receives the event and calls `OrderPrinter`, an interface. `ConsoleOrderPrinter` implements it, and `OrderReceiptFormatter` builds the text.
- The formatter is tolerant: a missing field is printed as `-`, so an incomplete message is still printed instead of failing.

| Problem | Behavior |
|---|---|
| Message is not valid JSON | Sent to `pedidos.print-service.DLT`, byte for byte, without retrying |
| Any other error while printing | Retried twice, 1 second apart, then sent to the dead letter topic, so one bad record never blocks the rest and can still be replayed |

## Configuration

| Property | Default | Description |
|---|---|---|
| `KAFKA_BOOTSTRAP_SERVERS` (env) | `localhost:9092` | Kafka address |
| `ZIPKIN_ENDPOINT` (env) | `http://localhost:9411/api/v2/spans` | Where traces are sent |
| `LOGGING_STRUCTURED_FORMAT_CONSOLE` (env) | (not set) | `ecs` switches the logs to JSON. Docker Compose leaves it unset here, so receipts stay readable. |
| `app.kafka.orders-topic` | `pedidos` | Topic to consume |
| `app.kafka.dead-letter-topic` | `pedidos.print-service.DLT` | Where records it cannot print go. Created on startup if missing. |
| `spring.kafka.consumer.group-id` | `print-service` | Consumer group |
| `spring.kafka.consumer.auto-offset-reset` | `earliest` | A new group reads the topic from the beginning |

## Observability

| Endpoint | Notes |
|---|---|
| `/actuator/health` | Includes `kafka` (custom `KafkaHealthIndicator`) |
| `/actuator/health/readiness` | Doesn't include Kafka, because the service has no business API. Used by the Docker health check, see [Health and readiness](../../docs/diagrams/health-and-readiness.md) |
| `/actuator/health/liveness` | Ignores Kafka |
| `/actuator/info` | Name, description, build version and time, Java, OS |
| `/actuator/metrics/orders.printed` | Orders printed |
| `/actuator/metrics/kafka.consumer.fetch.manager.records.lag.max` | Consumer lag: how many records the service is behind |
| `/actuator/prometheus` | Every metric in Prometheus format |

## Code structure

```
com.ordermanagement.print
├── config/                 Kafka consumer, error handler and dead letter topic, tracing
├── health/                 KafkaHealthIndicator
├── messaging/              OrderCreatedListener, OrderCreatedEvent
└── printer/                OrderPrinter (interface), ConsoleOrderPrinter, OrderReceiptFormatter
```
