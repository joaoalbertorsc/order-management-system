# Query and status update flow

Once stored, orders are read and moved through their lifecycle on the processing-service.

## Reading orders

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant PS as processing-service
    participant DB as MongoDB

    Client->>PS: GET /orders?status=CREATED&page=0&size=20
    PS->>DB: find by status, sorted by createdAt desc
    DB-->>PS: page of orders
    PS-->>Client: 200 OK + content, page, size, totalElements, totalPages

    Client->>PS: GET /orders/{id}
    PS->>DB: findById
    alt found
        PS-->>Client: 200 OK + order
    else not found
        PS-->>Client: 404 Not Found
    end
```

## Changing the status

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant PS as processing-service
    participant DB as MongoDB

    Client->>PS: PATCH /orders/{id}/status with status CONFIRMED
    PS->>DB: findById
    alt not found
        PS-->>Client: 404 Not Found
    else transition not allowed by the lifecycle
        PS-->>Client: 409 Conflict + currentStatus, allowedStatuses
    else transition allowed
        PS->>DB: save (optimistic lock on version)
        alt saved
            PS-->>Client: 200 OK + updated order
        else changed meanwhile by another request
            PS-->>Client: 409 Conflict, reload and retry
        end
    end
```

A missing or unknown status is refused with `400` before MongoDB is called. If MongoDB is down, every request above answers `503` with `Retry-After: 5` within a few seconds (see [Health and readiness](health-and-readiness.md#mongodb-goes-down-and-returns)).

The allowed transitions are in the [order lifecycle diagram](../../processing-service/docs/diagrams/order-lifecycle.md).
