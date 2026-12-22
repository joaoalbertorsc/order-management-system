# Order Management System

**English** | [Português (Brasil)](README.pt-BR.md)

Event-driven order management built with Spring Boot microservices, Kafka and MongoDB.

## Context

When one application receives an order, stores it and notifies everyone who needs it, a failure in any step can lose the order or block the customer, and every new step changes the same code.

This project started as a microservices course exercise: split that work into small services that communicate only through events, using Spring Boot, Kafka, MongoDB and Actuator. After the required scope was done, I extended it with what such a system needs outside a classroom: surviving failures, being observable and being tested against real infrastructure.

## Action

An order is accepted over REST and published to Kafka. Two independent services then consume it: one stores it in MongoDB, the other prints it to the console.

```mermaid
flowchart LR
    client([Client])
    order["order-service<br/>:8081"]
    kafka[["Kafka topic<br/>pedidos"]]
    processing["processing-service<br/>:8082"]
    print["print-service<br/>:8083"]
    mongo[("MongoDB<br/>orders")]
    console[/Console/]

    client -- "POST /orders" --> order
    order -- "OrderCreatedEvent" --> kafka
    kafka -- "consumer group<br/>processing-service" --> processing
    kafka -- "consumer group<br/>print-service" --> print
    processing --> mongo
    print --> console
    client -- "GET /orders<br/>PATCH /orders/{id}/status" --> processing
```

| Service | Port | Responsibility | CI |
|---|---|---|---|
| [order-service](order-service/docs/README.md) | 8081 | Receives orders (`POST /orders`), validates them and publishes them to the `pedidos` topic | [![order-service](https://github.com/joaoalbertorsc/order-management-system/actions/workflows/order-service.yml/badge.svg?branch=main)](https://github.com/joaoalbertorsc/order-management-system/actions/workflows/order-service.yml) |
| [processing-service](processing-service/docs/README.md) | 8082 | Consumes `pedidos`, stores each order in MongoDB, lists orders and updates their status | [![processing-service](https://github.com/joaoalbertorsc/order-management-system/actions/workflows/processing-service.yml/badge.svg?branch=main)](https://github.com/joaoalbertorsc/order-management-system/actions/workflows/processing-service.yml) |
| [print-service](print-service/docs/README.md) | 8083 | Consumes `pedidos` and prints each order to the console | [![print-service](https://github.com/joaoalbertorsc/order-management-system/actions/workflows/print-service.yml/badge.svg?branch=main)](https://github.com/joaoalbertorsc/order-management-system/actions/workflows/print-service.yml) |

On top of that flow, each risk has its own answer:

| Risk | What was done |
|---|---|
| Kafka goes down | Bounded timeouts and a circuit breaker: the client gets a clear `503` instead of waiting or a false success |
| MongoDB goes down | The API answers `503` quickly; orders wait in Kafka and are retried with exponential backoff |
| A message cannot be processed | It moves to a dead letter topic and the next orders go on |
| The client repeats a request | An optional `Idempotency-Key` returns the original order instead of creating another |
| Too many orders at once | A rate limiter answers `429` and says when to try again |
| Something goes wrong and nobody knows where | Health and readiness probes, a Grafana dashboard, and one Zipkin trace per order across the three services |

The reasons behind these choices are in the [design decisions](docs/architecture.md#design-decisions).

## Result

**Every required item of the exercise is delivered**, plus two of its three optional extras (Zipkin and full Docker setup; Eureka was left out):

| Requirement | Where |
|---|---|
| `POST /orders` publishing to the `pedidos` topic | [order-service](order-service/docs/README.md) |
| Consumer that stores orders in MongoDB | [processing-service](processing-service/docs/README.md) |
| Second consumer that prints orders to the console | [print-service](print-service/docs/README.md) |
| Actuator enabled in every service | [Observability](#observability-spring-boot-actuator) |
| Custom exceptions (invalid order, Kafka failure, ...) | [Error handling](docs/architecture.md#error-handling) |
| Order listing and status update | [processing-service API](processing-service/docs/README.md#rest-api) |
| SOLID, modular code | [Design decisions](docs/architecture.md#design-decisions) |
| Extra: full Docker setup | [docker-compose.yml](docker-compose.yml) |
| Extra: distributed tracing with Zipkin | [Tracing and logs](#tracing-and-logs) |

**The failure handling was checked by causing the failures** in the Docker environment:

| Situation | What happened |
|---|---|
| Kafka stopped | Orders refused with `503`; once the circuit opened, in about 10 ms each. Orders were accepted again after Kafka returned |
| MongoDB stopped for about 90 s | Queries answered `503` in about 3 s; the waiting order was stored after MongoDB returned, none lost |
| Malformed message on the topic | Moved unchanged to both dead letter topics; the next order was processed normally |
| Same order sent 3 times with one key, once after a restart | One order stored |
| Burst of 300 orders | 99 accepted, 201 answered `429`; back to normal within 2 s |

**The quality is measured on every change:** 87 tests, including integration tests with real Kafka and MongoDB, cover about 95% of lines and 90% of branches, and CI fails if coverage drops below its minimum.

## Tech stack

- Java 21, Spring Boot 3.5
- Spring for Apache Kafka (producer and consumers)
- Spring Data MongoDB
- Spring Boot Actuator (health, info and metrics)
- springdoc-openapi: OpenAPI 3 spec and Swagger UI for the REST APIs
- Resilience4j (circuit breaker around the Kafka producer, rate limiter on `POST /orders`)
- Prometheus and Grafana, with a ready-made dashboard
- Micrometer Tracing with Zipkin, and JSON logs (ECS) carrying the trace ID in the order-service and processing-service
- Apache Kafka 3.9 in KRaft mode (no ZooKeeper), MongoDB 7, Kafka UI
- Docker Compose for the whole environment
- JUnit 5, Mockito, AssertJ, MockMvc and Testcontainers (real Kafka and MongoDB) for tests, JaCoCo for coverage
- GitHub Actions, with one CI workflow per service and one for Docker

## Project structure

```
order-management-system/
├── .github/workflows/       # CI: one GitHub Actions workflow per service, plus one for Docker
├── contracts/               # Sample OrderCreatedEvent every service is tested against
├── docs/                    # System-wide documentation and diagrams
│   ├── architecture.md
│   ├── requests.http        # Ready-to-run HTTP requests (IntelliJ / VS Code REST Client)
│   └── diagrams/
├── order-service/           # REST API + Kafka producer
│   ├── docs/                # Service documentation and diagrams
│   ├── Dockerfile
│   └── src/
├── processing-service/      # Kafka consumer + MongoDB + query/status API
│   ├── docs/
│   ├── Dockerfile
│   └── src/
├── print-service/           # Kafka consumer that prints orders
│   ├── docs/
│   ├── Dockerfile
│   └── src/
├── monitoring/              # Prometheus scrape config, Grafana data source and dashboard
├── docker-compose.yml       # Kafka, MongoDB, Kafka UI, Prometheus, Grafana, Zipkin and the services
├── pom.xml                  # Parent Maven project (aggregates the three modules)
└── mvnw / mvnw.cmd          # Maven wrapper, no local Maven install needed
```

Each service is its own Maven module with its own `pom.xml`, `Dockerfile`, configuration and docs. The services share no code: each keeps its own copy of the event it reads, so you can build, deploy and change each one on its own. See [why](docs/architecture.md#design-decisions).

## Running

Requirements: Docker. To run the services outside Docker you also need Java 21.

### Option 1: everything in Docker

```bash
docker compose up -d --build
```

| What | URL |
|---|---|
| order-service | http://localhost:8081 (Swagger UI: `/swagger-ui.html`) |
| processing-service | http://localhost:8082 (Swagger UI: `/swagger-ui.html`) |
| print-service | http://localhost:8083 |
| Kafka UI (browse topics and messages) | http://localhost:8090 |
| Grafana (Order Management dashboard, no login needed to view) | http://localhost:3000 |
| Prometheus | http://localhost:9090 |
| Zipkin (traces) | http://localhost:9411 |
| Kafka (from the host) | `localhost:9092` |
| MongoDB (from the host) | `mongodb://localhost:27017/order_management` |

Follow the receipts printed by the print-service:

```bash
docker compose logs -f print-service
```

Stop everything (add `-v` to also delete the MongoDB and Prometheus data; Kafka messages are lost either way, since Kafka has no volume):

```bash
docker compose down
```

### Option 2: infrastructure in Docker, services from the IDE or Maven

```bash
docker compose up -d kafka mongodb kafka-ui zipkin
```

Prometheus is left out because it only scrapes the services that run in Docker.

Then run each `*Application` class from your IDE, or one service per terminal:

```bash
./mvnw -pl order-service spring-boot:run
```

```bash
./mvnw -pl processing-service spring-boot:run
```

```bash
./mvnw -pl print-service spring-boot:run
```

On Windows use `mvnw.cmd` instead of `./mvnw`.

## Trying the flow

1. Create an order:

```bash
curl -i -X POST http://localhost:8081/orders -H "Content-Type: application/json" -d '{"customerName":"Ana Souza","customerEmail":"ana@example.com","items":[{"productId":"SKU-1","productName":"Mechanical keyboard","quantity":2,"unitPrice":150.00},{"productId":"SKU-2","productName":"Mouse","quantity":1,"unitPrice":79.90}]}'
```

The response is `202 Accepted` with the generated order `id`.

2. See it printed by the print-service (`docker compose logs print-service`).
3. Read it from MongoDB through the processing-service:

```bash
curl http://localhost:8082/orders
```

4. Move it through its lifecycle:

```bash
curl -X PATCH http://localhost:8082/orders/<order-id>/status -H "Content-Type: application/json" -d '{"status":"CONFIRMED"}'
```

[docs/requests.http](docs/requests.http) has requests for every endpoint, including the main error cases.

## Observability (Spring Boot Actuator)

Every service exposes these endpoints:

| Endpoint | What it shows |
|---|---|
| `/actuator/health` | Overall status plus details: Kafka connectivity (all services), MongoDB (processing-service), circuit breaker (order-service), disk space |
| `/actuator/health/liveness`, `/actuator/health/readiness` | Liveness and readiness probes. Docker health checks use readiness, which includes Kafka in the order-service and MongoDB in the processing-service. See [Health and readiness](docs/diagrams/health-and-readiness.md) |
| `/actuator/info` | Application name, build version and time, Java and OS details |
| `/actuator/metrics` | JVM, HTTP, Kafka client and custom business metrics |
| `/actuator/prometheus` | The same metrics in Prometheus format, scraped every 10 seconds |

Custom business metrics:

| Service | Metric |
|---|---|
| order-service | `orders.published`, `orders.publish.failures` |
| processing-service | `orders.stored`, `orders.duplicates` |
| print-service | `orders.printed` |

Example: http://localhost:8082/actuator/metrics/orders.stored

### Prometheus and Grafana

Docker Compose also starts Prometheus, which scrapes the three services, and Grafana, which opens on the **Order Management** dashboard. It shows whether each service is up, the Kafka circuit breaker, publish failures, orders published, stored and printed per minute, consumer lag, HTTP traffic and p95 latency, JVM heap and CPU. Nothing has to be configured by hand: the data source and the dashboard come from [monitoring/](monitoring). Viewing needs no login; to edit, sign in with Grafana's default `admin` / `admin`, for local use only.

### Tracing and logs

Each order is one trace in Zipkin, from `POST /orders` through the Kafka send to the processing-service and print-service listeners. The trace context travels in the Kafka record headers. Search by service in http://localhost:9411, or paste a trace ID from the logs. Actuator requests are not traced.

In Docker the order-service and processing-service log JSON in the Elastic Common Schema, with `traceId` and `spanId` on each line, ready for a log collector. The print-service keeps plain text, so its receipts stay readable, and so do all services run from the IDE; there the trace ID is in brackets.

## Tests

```bash
./mvnw verify
```

- **Unit tests** cover the business rules, idempotency keys (including simultaneous requests), the Kafka publisher's error handling and circuit breaker, the consumers' retries and dead letter topics, the order lifecycle and the receipt format.
- **MockMvc tests** cover each REST API, including error responses and the rate limit.
- **Integration tests** start each service against a real Kafka, and MongoDB for the processing-service, with [Testcontainers](https://testcontainers.com/): an order and its retry reach the topic once; orders are stored once and updated; bad records go to the dead letter topic; receipts are printed. Another test starts the order-service without Kafka and checks it answers `503` within seconds, opens the circuit and reports not ready. They need Docker and are skipped without it.
- **Contract tests** check that the producer writes, and both consumers read, the same sample event in [contracts/](contracts).

`verify` also writes a coverage report to each service's `target/site/jacoco/index.html`.

On GitHub, each service has its own workflow in [.github/workflows](.github/workflows). It runs that service's tests on every pull request, and every push to `main` or `develop`, that changes the service's code, the parent `pom.xml` or the contracts. It fails below 85% of lines or 70% of branches covered, and shows the coverage in the run summary. A `docker` workflow validates the Compose file and the monitoring config and builds the images.

## Documentation

- [Architecture](docs/architecture.md): how the services talk to each other, the event contract, error handling and design decisions
- System diagrams: [overview](docs/diagrams/system-overview.md), [create order flow](docs/diagrams/create-order-flow.md), [query and status update flow](docs/diagrams/query-and-status-flow.md), [deployment](docs/diagrams/deployment.md), [health and readiness](docs/diagrams/health-and-readiness.md)
- [order-service](order-service/docs/README.md), [processing-service](processing-service/docs/README.md), [print-service](print-service/docs/README.md)
