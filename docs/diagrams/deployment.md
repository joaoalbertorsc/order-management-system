# Deployment (Docker Compose)

`docker compose up -d --build` starts nine containers on one Docker network.

## Services and infrastructure

```mermaid
flowchart TB
    subgraph host["Your machine"]
        browser(["Browser / curl / IDE"])

        subgraph compose["Docker network: order-management-system_default"]
            order["oms-order-service<br/>8081"]
            processing["oms-processing-service<br/>8082"]
            print["oms-print-service<br/>8083"]
            kafka[["oms-kafka<br/>kafka:29092 (internal)<br/>localhost:9092 (host)"]]
            mongo[("oms-mongodb<br/>27017<br/>volume mongo-data")]
            kafkaui["oms-kafka-ui<br/>8090 on the host, 8080 inside"]
        end
    end

    browser -- ":8081" --> order
    browser -- ":8082" --> processing
    browser -- ":8083 actuator" --> print
    browser -- ":8090" --> kafkaui
    browser -. ":9092<br/>services run from the IDE" .-> kafka
    browser -. ":27017<br/>services run from the IDE" .-> mongo

    order -- "kafka:29092" --> kafka
    processing -- "kafka:29092" --> kafka
    print -- "kafka:29092" --> kafka
    processing -- "mongodb:27017" --> mongo
    kafkaui -- "kafka:29092" --> kafka
```

## Monitoring

```mermaid
flowchart LR
    browser(["Browser"])

    subgraph compose["Docker network: order-management-system_default"]
        apps["oms-order-service :8081<br/>oms-processing-service :8082<br/>oms-print-service :8083"]
        prometheus[("oms-prometheus<br/>9090<br/>volume prometheus-data")]
        grafana["oms-grafana<br/>3000"]
        zipkin["oms-zipkin<br/>9411"]
    end

    browser -- ":3000" --> grafana
    browser -- ":9090" --> prometheus
    browser -- ":9411" --> zipkin
    grafana -- "queries" --> prometheus
    prometheus -- "/actuator/prometheus<br/>every 10 s" --> apps
    apps -- "spans" --> zipkin
```

Prometheus and Grafana read their configuration from [monitoring/](../../monitoring). Zipkin keeps traces in memory, so they are lost when its container restarts.

## Startup order

Docker health checks control the startup order:

1. `kafka`, `mongodb`, `prometheus` and `zipkin` start first. Kafka is healthy once its broker API answers. MongoDB is healthy once `ping` succeeds.
2. The three services and `kafka-ui` start once Kafka is healthy. The processing-service also waits for MongoDB (`depends_on: condition: service_healthy`). Grafana only waits for the Prometheus container to start.
3. Each service is healthy once `/actuator/health/readiness` returns `UP`. While Kafka is down the order-service turns `unhealthy`, and so does the processing-service while MongoDB is down, until the dependency is back. See [Health and readiness](health-and-readiness.md).

Every container has `restart: unless-stopped`: Docker starts it again if its process exits, and also when Docker itself restarts, until you run `docker compose stop` or `down`. A container that is running but unhealthy is not restarted.

## Kafka listeners

Kafka advertises two addresses:

| Listener | Address | Used by |
|---|---|---|
| `PLAINTEXT` | `kafka:29092` | Containers on the Docker network |
| `PLAINTEXT_HOST` | `localhost:9092` | Applications running on the host (e.g. the IDE) |

## Environment variables

Docker Compose sets these variables. The defaults suit a service running on the host.

| Variable | Set on | Default | In Docker Compose |
|---|---|---|---|
| `KAFKA_BOOTSTRAP_SERVERS` | all services | `localhost:9092` | `kafka:29092` |
| `MONGODB_URI` | processing-service | `mongodb://localhost:27017/order_management` | `mongodb://mongodb:27017/order_management` |
| `ZIPKIN_ENDPOINT` | all services | `http://localhost:9411/api/v2/spans` | `http://zipkin:9411/api/v2/spans` |
| `LOGGING_STRUCTURED_FORMAT_CONSOLE` | order-service, processing-service | not set (plain text) | `ecs` (JSON) |

## Images

Each service image is built in two stages: Maven builds the jar, then only that jar is copied onto a small Java 21 runtime image (`eclipse-temurin:21-jre-alpine`). The container runs as a non-root user.
