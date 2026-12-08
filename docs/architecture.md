# System design

## 1. Components

```mermaid
flowchart LR
    user(["User in browser"])

    subgraph FE["Frontend: React 18 + Vite, port 5173"]
        app["App.jsx<br/>Market, Ticket, Holdings, Order history"]
        api["api.js<br/>fetch /api/..."]
        app --> api
    end

    proxy["Vite dev proxy<br/>/api → localhost:8080"]

    subgraph BE["Backend: Spring Boot 3, port 8080"]
        stockCtl["StockController<br/>GET /api/stocks"]
        tradeCtl["TradingController<br/>GET /api/portfolio<br/>GET /api/orders, /api/orders/{id}<br/>POST /api/orders, /api/reset"]
        market["MarketService<br/>simulated prices<br/>@Scheduled every 3s"]
        trading["TradingService<br/>submit / execute"]
        relay["OutboxRelay<br/>@Scheduled every 200 ms<br/>advisory lock = 1 active relay"]
        consumer["OrderConsumer<br/>@KafkaListener"]
    end

    subgraph DB["PostgreSQL 16, port 5432"]
        tables[("accounts<br/>holdings<br/>orders")]
        outbox[("outbox")]
    end

    subgraph K["Apache Kafka, port 9092"]
        topic[("topic: orders<br/>3 partitions<br/>key = account id")]
    end

    user --> app
    api -->|HTTP JSON| proxy
    proxy --> stockCtl
    proxy --> tradeCtl
    stockCtl --> market
    tradeCtl --> trading
    trading -->|"submit: ONE transaction<br/>order PENDING + outbox row"| tables
    trading --> outbox
    relay -->|"read unpublished,<br/>mark published"| outbox
    relay -->|"send (acks=all)"| topic
    topic -->|consume in partition order| consumer
    consumer -->|execute| trading
    trading -->|"execute: lock account,<br/>FILLED / REJECTED"| tables
    trading -->|reads prices| market
```

## 2. Placing an order

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant FE as Frontend
    participant C as TradingController
    participant T as TradingService
    participant DB as PostgreSQL
    participant R as OutboxRelay
    participant K as Kafka "orders"
    participant L as OrderConsumer

    U->>FE: Click Buy / Sell
    FE->>C: POST /api/orders {symbol, side, quantity}
    C->>T: submit(request)
    alt unknown symbol or invalid input
        T-->>FE: 404 / 400 error
    else valid
        T->>DB: BEGIN
        T->>DB: INSERT orders (PENDING)
        T->>DB: INSERT outbox (OrderEvent JSON)
        T->>DB: COMMIT
        C-->>FE: 202 Accepted, status PENDING
        FE-->>U: "Order sent…"

        loop every 200 ms
            R->>DB: pg_try_advisory_xact_lock + SELECT unpublished ORDER BY id
            alt Kafka unavailable
                R->>K: send
                K--xR: timeout
                R->>DB: attempts + 1, last_error (row stays unpublished)
            else Kafka available
                R->>K: send (key = account id)
                K-->>R: ack (acks=all)
                R->>DB: SET published_at = now()
            end
        end

        K->>L: deliver in partition order
        L->>T: execute(event)
        T->>DB: SELECT account FOR UPDATE
        Note over T,DB: skip if order is no longer PENDING (duplicate delivery)<br/>check cash / shares at current market price
        T->>DB: update cash, holdings, order FILLED or REJECTED

        loop every 300 ms, up to 15 s
            FE->>C: GET /api/orders/{id}
            C-->>FE: PENDING / FILLED / REJECTED
        end
        FE-->>U: "Bought 10 AAPL at $230.12" or rejection reason
    end
```

## 3. Order status

```mermaid
stateDiagram-v2
    [*] --> PENDING: POST /api/orders (order + outbox row committed)
    PENDING --> PENDING: Kafka down, the outbox keeps retrying
    PENDING --> FILLED: consumer executed it
    PENDING --> REJECTED: not enough cash or shares
    FILLED --> [*]
    REJECTED --> [*]
```

## 4. Database schema

```mermaid
erDiagram
    accounts ||--o{ holdings : has
    accounts ||--o{ orders : places
    orders ||..o| outbox : "event for (aggregate_id)"

    accounts {
        varchar id PK
        numeric cash
        numeric starting_cash
    }
    holdings {
        bigserial id PK
        varchar account_id FK
        varchar symbol
        int quantity
        numeric cost
    }
    orders {
        bigserial id PK
        varchar account_id FK
        varchar symbol
        varchar side
        int quantity
        numeric price
        numeric total
        varchar status
        varchar message
        timestamptz created_at
        timestamptz updated_at
    }
    outbox {
        bigserial id PK
        varchar aggregate_type
        varchar aggregate_id
        varchar topic
        varchar message_key
        text payload
        timestamptz created_at
        timestamptz published_at
        int attempts
        varchar last_error
    }
```

## 5. Background jobs

- The frontend calls `GET /api/stocks`, `/api/portfolio` and `/api/orders` every 3 seconds.
- `MarketService` moves prices every 3 seconds.
- `OutboxRelay.publishPending` runs every 200 ms. `OutboxRelay.deleteOldPublished` runs hourly and removes published rows older than 24 hours.
