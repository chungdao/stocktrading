# Stock Trading: Event-Driven Order Processing with Apache Kafka

A paper-trading app: React frontend, Spring Boot backend, and **Apache Kafka** for order processing.
Users buy and sell stocks at simulated prices with a $100,000 practice account.

The project shows how to put an event-driven, asynchronous order pipeline behind a REST API, along with the trade-offs that design brings.

```
stocktrading/
├── backend/             Spring Boot 3 (Java 17, Maven): REST API on :8080, Kafka producer + consumer
├── frontend/            React 18 + Vite: UI on :5173
├── docs/architecture.md System design diagrams (Mermaid)
└── docker-compose.yml   Single-node Apache Kafka (KRaft mode, no ZooKeeper)
```

## Highlights

- **Asynchronous order pipeline:** `POST /api/orders` validates the order, publishes it to Kafka and returns `202 Accepted` right away. A consumer executes it later.
- **Ordering guarantee:** messages are keyed by account, so all orders of an account go to the same partition and run in the order they were placed.
- **Idempotent consumer:** redelivered messages are detected and skipped, so an order never executes twice (Kafka delivers *at least once*).
- **Reliable producer:** `acks=all` and `enable.idempotence=true` stop the broker from losing or duplicating messages when the producer retries.
- **Poison-message safety:** `ErrorHandlingDeserializer` logs and skips a malformed message instead of blocking its partition.
- **Fails fast:** if the broker is down, the API returns `503` within about 5 seconds (`max.block.ms`) and the order is marked `REJECTED`. It doesn't hang.
- **Integration tests on a real broker:** `@EmbeddedKafka` tests cover fills, rejections and ordering.

## Architecture

```
Browser --POST /api/orders--> TradingController --publish--> Kafka topic "orders"
        <--202 {id, PENDING}--                                      |
                                                                    v
Browser --GET /api/orders/{id}--> FILLED / REJECTED  <-- OrderConsumer -> TradingService.execute
```

Full diagrams (component view, sequence diagram, order state machine) are in **[docs/architecture.md](docs/architecture.md)**.

Browsers can't talk to Kafka directly, so the frontend still uses HTTP. Kafka sits between the API layer and the trading engine.

1. The HTTP request only checks the input, records the order as `PENDING` and publishes an `OrderEvent`.
2. `OrderConsumer` (`@KafkaListener`) reads events in partition order and calls `TradingService.execute`.
3. The engine checks cash or shares at the *current* market price and marks the order `FILLED` or `REJECTED`.
4. The frontend polls `GET /api/orders/{id}` until the order is no longer `PENDING`.

## Run it

You need Java 17+, Maven, Node 18+, and Docker.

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

**Tests** (they start an embedded Kafka broker, so Docker isn't needed):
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
| `max.block.ms` | `5000` | Fail fast with a `503` instead of blocking a web thread for the default 60s. |
| `group-id` | `trading-engine` | Consumers in one group share partitions. Other systems (notifications, audit) would use their own groups and each get every message. |
| `auto-offset-reset` | `earliest` | A new consumer group starts from the beginning of the topic, so no order is skipped. |
| Value deserializer | `ErrorHandlingDeserializer` → `JsonDeserializer` | A malformed message is logged and skipped instead of blocking the partition. |

## Design decisions: why Kafka?

### The problem

In the first version, `POST /api/orders` executed the trade inside the HTTP request, behind a `synchronized` lock. Under a burst of clicks every request waited for that lock, and the web layer and the trading engine could only scale together.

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

An in-memory trade takes microseconds, and Tomcat handles 200 requests at once by default. At small scale, raw click volume isn't the real bottleneck. The limits of this version are its **in-memory state** and **single instance** (see below). Kafka was chosen because it fits an **enterprise ecosystem**: many teams and services reacting to the same order events, replay and audit, and scaling intake and execution separately.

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

- The account and orders live **in memory**. They reset on restart and limit the app to one backend instance.
- There is **one shared account** (no login), so every message uses the same key and only one partition is busy.
- Saving an order and publishing it are **not atomic**. A crash between the two could leave an order `PENDING`.
- Single broker, replication factor 1, no security. Fine locally, not for production.

## Roadmap: towards production

- [ ] **PostgreSQL + transactional outbox:** save the order and an outbox row in one DB transaction. A relay (or Debezium CDC) publishes it to Kafka. This makes saving and publishing atomic.
- [ ] **User accounts:** key messages by account id so the 3 partitions (and up to 3 consumer instances) process accounts in parallel.
- [ ] **Dead-letter topic:** `DefaultErrorHandler` + `DeadLetterPublishingRecoverer` with retry and backoff for messages that keep failing.
- [ ] **Schema Registry + Avro/Protobuf:** schemas with checked compatibility, so producers and consumers can evolve separately.
- [ ] **Push results:** an `order-results` topic forwarded to the browser over WebSocket/SSE instead of polling.
- [ ] **More consumers:** notification and audit services in their own consumer groups, and Kafka Streams for live P&L and volume stats.
- [ ] **Observability:** consumer lag, throughput and error metrics (Micrometer + Prometheus/Grafana), and tracing headers across HTTP and Kafka.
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

Java 17 · Spring Boot 3.3 · Spring for Apache Kafka · Apache Kafka 3.8 (KRaft) · React 18 · Vite 5 · Docker Compose · JUnit 5 + Embedded Kafka
