# System overview

## Order flow

The services, the infrastructure they need and how an order moves between them.

```mermaid
flowchart LR
    client(["Client / HTTP"])

    subgraph services[Microservices]
        order["order-service<br/>:8081<br/>REST API + Kafka producer"]
        processing["processing-service<br/>:8082<br/>Kafka consumer + REST API"]
        print["print-service<br/>:8083<br/>Kafka consumer"]
    end

    subgraph infra[Infrastructure]
        kafka[["Kafka<br/>topic pedidos<br/>3 partitions"]]
        processingDlt[["Kafka<br/>pedidos.processing-service.DLT"]]
        printDlt[["Kafka<br/>pedidos.print-service.DLT"]]
        mongo[("MongoDB<br/>db order_management<br/>collection orders")]
    end

    console[/"Console output"/]

    client -- "POST /orders" --> order
    order -- "publish OrderCreatedEvent<br/>key = orderId" --> kafka
    kafka -- "consumer group processing-service" --> processing
    kafka -- "consumer group print-service" --> print
    processing -- "insert / find / update" --> mongo
    print -- "receipt" --> console
    client -- "GET /orders<br/>GET /orders/{id}<br/>PATCH /orders/{id}/status" --> processing
    processing -. "records it cannot store" .-> processingDlt
    print -. "records it cannot print" .-> printDlt
```

Key points:

- The only link between the services is the `pedidos` topic. No service calls another directly.
- Both consumers get **every** order because they belong to different consumer groups.
- The processing-service owns the MongoDB data, so it also serves the read API.
- Each consumer has its own dead letter topic for the records it cannot handle.

## Observability

The tools that watch the system. None of them is part of the order flow, so the services keep working without them.

```mermaid
flowchart LR
    user(["Developer"])

    subgraph services["order-service, processing-service, print-service"]
        actuator["Spring Boot Actuator<br/>health, info, metrics, prometheus"]
        tracing["Micrometer Tracing"]
        logs["Logs with traceId and spanId<br/>JSON (ECS) in Docker, except print-service"]
    end

    prometheus["Prometheus<br/>:9090"]
    grafana["Grafana<br/>:3000<br/>Order Management dashboard"]
    zipkin["Zipkin<br/>:9411"]
    kafkaui["Kafka UI<br/>:8090"]
    kafka[["Kafka"]]

    prometheus -- "scrapes every 10 s" --> actuator
    grafana -- "queries" --> prometheus
    tracing -- "sends spans" --> zipkin
    kafkaui -- "reads topics and consumer groups" --> kafka

    user -- "dashboard" --> grafana
    user -- "traces" --> zipkin
    user -- "messages" --> kafkaui
    user -- "docker compose logs" --> logs
```

How the health endpoints relate to Kafka and MongoDB is in [Health and readiness](health-and-readiness.md).
