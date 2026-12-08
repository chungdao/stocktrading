# Stock Trading

A paper-trading app: React frontend + Spring Boot backend.
Orders go through Apache Kafka. Prices are simulated and your account (starts at $100,000) lives in memory, so it resets when the backend restarts.

```
stocktrading/
├── backend/    Spring Boot 3 (Java 17, Maven) – REST API on :8080
└── frontend/   React 18 + Vite – UI on :5173
```

## Run it

You need Java 17+, Maven, Node 18+, and Docker (for Kafka).

**1. Kafka**
```bash
docker compose up -d
```
This starts a single Apache Kafka broker on `localhost:9092`. To use another broker, set `KAFKA_BOOTSTRAP_SERVERS`.

**2. Backend**
```bash
cd backend
mvn spring-boot:run
```

**3. Frontend** (in another terminal)
```bash
cd frontend
npm install
npm run dev
```

Open http://localhost:5173. Vite forwards `/api` calls to the backend on port 8080.

## How orders flow

Browsers can't talk to Kafka directly, so the frontend still uses HTTP. The backend puts each order on Kafka and executes it from there:

```
Browser --POST /api/orders--> TradingController --publish--> Kafka topic "orders"
        <--202 {id, PENDING}--                                      |
                                                                    v
Browser --GET /api/orders/{id}--> FILLED / REJECTED  <-- OrderConsumer -> TradingService.execute
```

- The HTTP request only checks the input and queues the order, so it returns fast even when many users click at once. Kafka holds the backlog.
- One consumer executes orders in sequence. Every message uses the same key, so they all land on one partition and run in the order they were placed (a SELL can depend on the BUY before it). Once there are user accounts, key by account id so accounts are processed in parallel.
- The consumer skips orders that were already handled, so a redelivered message can't execute twice.
- If Kafka is down, `POST /api/orders` returns 503 within about 5 seconds and the order is marked REJECTED.

## API

| Method | Path              | What it does                                   |
|--------|-------------------|------------------------------------------------|
| GET    | /api/stocks       | Current prices                                 |
| GET    | /api/portfolio    | Cash, holdings, total gain or loss             |
| GET    | /api/orders       | Order history with status, newest first        |
| GET    | /api/orders/{id}  | One order: `PENDING`, `FILLED` or `REJECTED`   |
| POST   | /api/orders       | `{ "symbol": "AAPL", "side": "BUY", "quantity": 10 }` → `202` with a `PENDING` order |
| POST   | /api/reset        | Reset the account                              |

## Where to go next

- Replace `MarketService` with a real market-data provider.
- Replace the in-memory `TradingService` state with a database (Spring Data JPA + PostgreSQL). Then you can run several backend instances behind one Kafka topic.
- Add login so each user has their own account.
