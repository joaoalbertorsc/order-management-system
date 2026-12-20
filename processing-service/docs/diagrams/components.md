# processing-service components

The service has two entry points. The **Kafka listener** writes new orders, and the **REST controller** reads them and changes their status. Each entry point has its own service class, and both use the same repository.

```mermaid
flowchart LR
    kafka[["Kafka topic pedidos"]]
    client([Client])
    mongo[("MongoDB<br/>orders")]

    subgraph messaging[messaging]
        listener[OrderCreatedListener]
        validator[OrderEventValidator]
        event[OrderCreatedEvent]
    end

    subgraph api[api]
        controller[OrderController]
        handler[GlobalExceptionHandler]
    end

    subgraph service[service]
        processing[OrderProcessingService]
        orderService[OrderService]
    end

    subgraph domain[domain]
        order["Order<br/>changeStatus() enforces the lifecycle"]
        status[OrderStatus]
    end

    repo[OrderRepository]
    errorHandler["DefaultErrorHandler<br/>backoff up to 5 min, then DLT"]
    dlt[["pedidos.processing-service.DLT"]]

    kafka -- "JSON" --> listener
    listener -- "deserialized" --> event
    listener --> processing
    processing --> validator
    processing -- "insert" --> repo
    listener -. "exceptions" .-> errorHandler
    errorHandler -- "unprocessable records" --> dlt

    client -- "GET / PATCH" --> controller
    controller --> orderService
    orderService -- "find / save" --> repo
    orderService -- "changeStatus" --> order
    order --> status
    controller -. "exceptions" .-> handler
    handler -- "400 / 404 / 409 / 503 / 500" --> client

    repo --> mongo
```

| Class | Responsibility |
|---|---|
| `OrderCreatedListener` | Receives Kafka records and hands them to the service |
| `OrderProcessingService` | Validates an event and stores it, ignoring duplicates |
| `OrderService` | Lists orders, finds one, changes its status |
| `Order` | Holds the data and refuses status changes the lifecycle doesn't allow |
| `OrderRepository` | MongoDB access (Spring Data) |
| `DefaultErrorHandler` | Retries transient failures with exponential backoff and sends what still fails, or can never succeed, to the dead letter topic |
| `GlobalExceptionHandler` | Turns exceptions into Problem Details responses, including `503` when MongoDB is unavailable |
