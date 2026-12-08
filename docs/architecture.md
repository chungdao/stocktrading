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
        cors["CorsConfig"]
        stockCtl["StockController<br/>GET /api/stocks"]
        tradeCtl["TradingController<br/>GET /api/portfolio<br/>GET /api/orders, /api/orders/{id}<br/>POST /api/orders, /api/reset"]
        market["MarketService<br/>simulated prices<br/>@Scheduled every 3s"]
        trading["TradingService<br/>in-memory account<br/>cash, holdings, orders"]
        producer["OrderProducer"]
        consumer["OrderConsumer<br/>@KafkaListener"]
    end

    subgraph K["Apache Kafka, port 9092 (docker-compose)"]
        topic[("topic: orders<br/>3 partitions<br/>key = default-account")]
    end

    user --> app
    api -->|HTTP JSON| proxy --> cors
    cors --> stockCtl
    cors --> tradeCtl
    stockCtl --> market
    tradeCtl -->|"submit: record PENDING"| trading
    tradeCtl -->|publish| producer
    producer -->|OrderEvent JSON| topic
    topic -->|consume one at a time| consumer
    consumer -->|"execute: FILLED / REJECTED"| trading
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
    participant P as OrderProducer
    participant K as Kafka "orders"
    participant L as OrderConsumer

    U->>FE: Click Buy / Sell
    FE->>C: POST /api/orders {symbol, side, quantity}
    C->>T: submit(request)
    alt unknown symbol or invalid input
        T-->>FE: 404 / 400 error
    else valid
        T-->>C: Order PENDING (id)
        C->>P: publish(order)
        alt Kafka unreachable (~5s)
            P->>T: reject(id)
            C-->>FE: 503 Order queue unavailable
        else sent
            C-->>FE: 202 Accepted, status PENDING
            FE-->>U: "Order sent…"
            P->>K: OrderEvent (key = default-account)
            K->>L: deliver in order
            L->>T: execute(event)
            Note over T: skip if already handled<br/>check cash / shares<br/>use current market price
            T->>T: mark FILLED or REJECTED
            loop every 300 ms, up to 15 s
                FE->>C: GET /api/orders/{id}
                C-->>FE: PENDING / FILLED / REJECTED
            end
            FE-->>U: "Bought 10 AAPL at $230.12" or rejection reason
        end
    end
```

## 3. Order status

```mermaid
stateDiagram-v2
    [*] --> PENDING: POST /api/orders accepted
    PENDING --> FILLED: consumer executed it
    PENDING --> REJECTED: not enough cash or shares
    PENDING --> REJECTED: Kafka publish failed
    FILLED --> [*]
    REJECTED --> [*]
```

## 4. Background refresh

Separately from orders, the frontend calls `GET /api/stocks`, `/api/portfolio` and `/api/orders` every 3 seconds. `MarketService` moves prices every 3 seconds.
