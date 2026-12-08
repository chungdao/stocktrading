# Stock Trading: Event-Driven Order Processing with Apache Kafka

A paper-trading app: React frontend, Spring Boot backend, **PostgreSQL**, and **Apache Kafka** for order processing.
Users buy and sell stocks at simulated prices with a $100,000 practice account.

The project shows how to build a reliable, event-driven order pipeline behind a REST API using the **transactional outbox pattern**, along with the trade-offs that design brings.

```
stocktrading/
├── backend/             Spring Boot 3 (Java 17, Maven): REST API on :8080, outbox relay, Kafka consumer
├── frontend/            React 18 + Vite: UI on :5173
├── docs/architecture.md System design diagrams (Mermaid)
└── docker-compose.yml   Apache Kafka (KRaft mode, no ZooKeeper) + PostgreSQL 16
```

## Highlights

- **Transactional outbox:** an order and its Kafka message are saved in **one PostgreSQL transaction**. No order without a message, no message without an order. The HTTP request never calls Kafka.
- **Stays up while Kafka is down:** orders are still accepted (`202` in milliseconds). They wait in the outbox and are published once the broker is back. Nothing is lost.
- **Ordering guarantee:** messages are keyed by account, so all orders of an account go to the same partition and run in the order they were placed. A single active relay (PostgreSQL advisory lock) keeps outbox order across backend instances.
- **Idempotent consumer:** at-least-once delivery means duplicates can happen. The consumer locks the account row and skips any order that is no longer `PENDING`, so an order never executes twice.
- **Reliable producer:** `acks=all` and `enable.idempotence=true` stop the broker from losing or duplicating messages when the producer retries.
- **Poison-message safety:** `ErrorHandlingDeserializer` logs and skips a malformed message instead of blocking its partition.
- **Correct money handling:** `NUMERIC(15,2)` columns and `BigDecimal`, never floating point. The schema is versioned with **Flyway**.
- **Integration tests on real infrastructure:** PostgreSQL via **Testcontainers** plus `@EmbeddedKafka`. They cover fills, rejections, ordering, the outbox, and duplicate delivery.

## Architecture

```
                          ┌─────────────── one DB transaction ───────────────┐
Browser --POST /api/orders--> TradingController -> INSERT orders (PENDING)    │
        <--202 {id, PENDING}--                     INSERT outbox  (OrderEvent)│
                          └───────────────────────────────────────────────────┘
                                                        |
                              OutboxRelay (every 200 ms) | SELECT unpublished -> send -> mark published
                                                        v
                                              Kafka topic "orders"
                                                        |
                                                        v
Browser --GET /api/orders/{id}--> FILLED / REJECTED <-- OrderConsumer -> TradingService.execute
                                                        (lock account row, update cash/holdings/order)
```

Full diagrams (component view, sequence diagram, order state machine) are in **[docs/architecture.md](docs/architecture.md)**.

1. The HTTP request checks the input and, in **one transaction**, saves the order as `PENDING` plus an `outbox` row containing the `OrderEvent` JSON.
2. `OutboxRelay` regularly reads unpublished outbox rows in id order, sends them to Kafka, and marks them published.
3. `OrderConsumer` (`@KafkaListener`) reads events in partition order and calls `TradingService.execute`, which locks the account row (`SELECT … FOR UPDATE`), checks cash or shares at the *current* market price, and marks the order `FILLED` or `REJECTED`.
4. The frontend polls `GET /api/orders/{id}` until the order is no longer `PENDING`.

## The transactional outbox pattern

**The problem it solves (the dual-write problem):** saving to the database and publishing to Kafka are two separate systems. Doing both from one request can't be made atomic:

| Order of operations | If the app crashes in between |
|---|---|
| Save order, then publish | The order is saved but never executed (stuck `PENDING` forever). |
| Publish, then save order | The message exists for an order that was never saved. |

**The fix:** write the message into an `outbox` table **in the same database transaction** as the order. The database guarantees both rows are committed or neither is. A separate relay then moves outbox rows to Kafka.

**Guarantees and how they're met:**

| Concern | How it's handled |
|---|---|
| Atomicity | Order + outbox row in one `@Transactional` method (`TradingService.submit`). |
| Delivery | The relay retries until Kafka confirms (`acks=all`). Failures are recorded in `attempts` and `last_error`. |
| Duplicates | Delivery is at-least-once (a crash after sending but before marking `published_at` re-sends). The consumer is idempotent. |
| Ordering | The relay reads in `id` order, stops at the first failed row, and only one relay runs at a time (`pg_try_advisory_xact_lock`), even with several backend instances. |
| Table growth | Published rows are deleted after 24 hours (`app.outbox.retention`). A partial index covers only unpublished rows. |

**Polling relay vs. CDC:** this project uses a polling relay, which is simple and needs no extra service. At larger scale, **Debezium** (Kafka Connect) can stream outbox rows from the PostgreSQL write-ahead log instead, with lower latency and no polling queries.

## Run it

You need Java 17+, Maven, Node 18+, and Docker.

**1. Kafka + PostgreSQL**
```bash
docker compose up -d
```
This starts Apache Kafka on `localhost:9092` and PostgreSQL on `localhost:5432` (database, user and password are all `stocktrading`). Flyway creates the tables when the backend starts. To use other servers, set `KAFKA_BOOTSTRAP_SERVERS`, `DB_URL`, `DB_USER` and `DB_PASSWORD`.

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

**Try the outbox:** run `docker stop stocktrading-kafka` and place an order. It is accepted and stays *Queued*. Run `docker start stocktrading-kafka` and it fills within seconds. To look at the outbox:
```bash
docker exec stocktrading-postgres psql -U stocktrading -c "select id, aggregate_id, published_at, attempts, last_error from outbox order by id desc limit 5;"
```

**Tests** (Docker must be running. Testcontainers starts PostgreSQL, and Kafka is embedded):
```bash
cd backend
mvn test
```

## Kafka configuration explained

From `backend/src/main/resources/application.properties` and `KafkaConfig`:

| Setting | Value | Why |
|---|---|---|
| Topic `orders` | 3 partitions | Partitions are Kafka's unit of parallelism. More partitions let more consumers share the load. |
| Message key | account id (`default-account` for now) | Same key, same partition, same order. A SELL can't overtake the BUY it depends on. |
| `acks` | `all` | The broker confirms only after every in-sync replica has the message. |
| `enable.idempotence` | `true` | Producer retries can't create duplicate messages. |
| Value serializer | `StringSerializer` | The outbox already stores the event as JSON, so the relay sends it unchanged. |
| `max.block.ms` | `5000` | The relay gives up quickly when the broker is down and retries on its next run, instead of blocking for the default 60s. |
| `group-id` | `trading-engine` | Consumers in one group share partitions. Other systems (notifications, audit) would use their own groups and each get every message. |
| `auto-offset-reset` | `earliest` | A new consumer group starts from the beginning of the topic, so no order is skipped. |
| Value deserializer | `ErrorHandlingDeserializer` → `JsonDeserializer` | A malformed message is logged and skipped instead of blocking the partition. |

## Design decisions: why Kafka?

### The problem

In the first version, `POST /api/orders` executed the trade inside the HTTP request, on in-memory state, behind a `synchronized` lock. Under a burst of clicks every request waited for that lock, and the web layer and the trading engine could only scale together.

### What Kafka brings

| Benefit | In this project |
|---|---|
| **Absorbs bursts** | Orders wait in Kafka, not on web server threads. The API stays responsive under load. |
| **Ordering per key** | Per-account order is guaranteed by the partition key. |
| **Separation** | Order intake (web) and order execution (engine) can be deployed, scaled and restarted on their own. |
| **Durability and replay** | Events are stored on disk and kept for a while. They can be replayed for recovery, debugging or audit. |
| **Fan-out** | New consumers (notifications, risk checks, analytics, a data lake) can subscribe without changing the trading code. |

### What it costs

- **Running another service:** a broker to deploy, monitor, secure and upgrade.
- **Delayed results:** the user gets the result later, so the client needs to poll (or use WebSocket/SSE), and edge cases like a long-`PENDING` order need handling.
- **Harder debugging:** one order's life spans HTTP, the broker and the consumer, so tracing and correlation ids become important.
- **At-least-once delivery:** consumers have to handle duplicates (done here with an idempotency check).

### Being honest about scale

A trade is a few small database writes, and Tomcat handles 200 requests at once by default. At small scale, raw click volume isn't the real bottleneck, and a well-indexed PostgreSQL database alone would handle a lot of it. Kafka was chosen because it fits an **enterprise ecosystem**: many teams and services reacting to the same order events, replay and audit, and scaling intake and execution separately.

### Alternatives considered

| Option | Good for | Downsides |
|---|---|---|
| **Plain REST + PostgreSQL** (row locking) | Most apps, up to thousands of active users. Simplest. | Large bursts wait on database locks. No event stream for other systems. |
| **Queue inside the backend** (`BlockingQueue`, single-thread executor, LMAX Disruptor) | Very low latency, one node | Queued orders are lost on a crash. Can't scale to several nodes. |
| **PostgreSQL as a queue** (`SELECT … FOR UPDATE SKIP LOCKED`) | A queue with no extra service | Lower throughput. No fan-out or replay. |
| **RabbitMQ** | Task and work queues, flexible routing, retry on failure | Messages are removed once processed (no replay). Keeping order across consumers needs extra setup. |
| **Redis Streams** | Lightweight, if Redis is already in use | Weaker durability guarantees by default. Smaller ecosystem. |
| **Managed cloud queues** (AWS SQS FIFO, Google Pub/Sub ordering keys, Azure Service Bus sessions) | Nothing to run. Per-key order is supported. | Tied to one cloud provider. Less replay and stream processing. |
| **Apache Kafka** ✅ | High throughput, ordered and replayable event streams, many consumers, Kafka Streams and Kafka Connect | The most complex to run. Results arrive later. |

**Rule of thumb:** use REST + database while one database handles the load and no other system needs the events. Use RabbitMQ or SQS for plain job queues. Use **Kafka** when events are a shared, long-lived data source that many services consume, which is the usual case in enterprise trading, payments and e-commerce.

## Current limitations

This is a demo, and these are known, deliberate simplifications:

- There is **one shared account** (no login), so every message uses the same key and only one partition is busy.
- Market prices are simulated in memory by each backend instance. With several instances, each would have its own prices.
- If the consumer keeps failing on a message (for example, the database is down), Spring Kafka's default error handler retries a few times and then skips it, leaving the order `PENDING`. A dead-letter topic would fix this (see roadmap).
- Single Kafka broker and single PostgreSQL, replication factor 1, no security. Fine locally, not for production.

## Roadmap: towards production

- [x] **PostgreSQL + transactional outbox:** the order and its outbox row are saved in one DB transaction, and a polling relay publishes to Kafka.
- [ ] **Debezium CDC:** replace the polling relay with Debezium's outbox event router (reads the PostgreSQL WAL).
- [ ] **User accounts:** key messages by account id so the 3 partitions (and up to 3 consumer instances) process accounts in parallel.
- [ ] **Dead-letter topic:** `DefaultErrorHandler` + `DeadLetterPublishingRecoverer` with retry and backoff for messages that keep failing.
- [ ] **Schema Registry + Avro/Protobuf:** schemas with checked compatibility, so producers and consumers can evolve separately.
- [ ] **Push results:** an `order-results` topic forwarded to the browser over WebSocket/SSE instead of polling.
- [ ] **More consumers:** notification and audit services in their own consumer groups, and Kafka Streams for live P&L and volume stats.
- [ ] **Observability:** consumer lag, outbox backlog, throughput and error metrics (Micrometer + Prometheus/Grafana), and tracing headers across HTTP and Kafka.
- [ ] **Production cluster:** 3+ brokers, `replication.factor=3`, `min.insync.replicas=2`, TLS/SASL and ACLs.

## API

| Method | Path              | What it does                                   |
|--------|-------------------|------------------------------------------------|
| GET    | /api/stocks       | Current prices                                 |
| GET    | /api/portfolio    | Cash, holdings, total gain or loss             |
| GET    | /api/orders       | Order history with status, newest first        |
| GET    | /api/orders/{id}  | One order: `PENDING`, `FILLED` or `REJECTED`   |
| POST   | /api/orders       | `{ "symbol": "AAPL", "side": "BUY", "quantity": 10 }` → `202` with a `PENDING` order |
| POST   | /api/reset        | Reset the account                              |

## Tech stack

Java 17 · Spring Boot 3.3 · Spring for Apache Kafka · Apache Kafka 3.8 (KRaft) · PostgreSQL 16 · Spring Data JPA · Flyway · React 18 · Vite 5 · Docker Compose · JUnit 5 · Testcontainers · Embedded Kafka
