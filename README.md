# Stock Trading

A paper-trading app: React frontend + Spring Boot backend.
Prices are simulated and your account (starts at $100,000) lives in memory, so it resets when the backend restarts.

```
stocktrading/
├── backend/    Spring Boot 3 (Java 17, Maven) – REST API on :8080
└── frontend/   React 18 + Vite – UI on :5173
```

## Run it

You need Java 17+, Maven, and Node 18+.

**1. Backend**
```bash
cd backend
mvn spring-boot:run
```

**2. Frontend** (in a second terminal)
```bash
cd frontend
npm install
npm run dev
```

Open http://localhost:5173. Vite forwards `/api` calls to the backend on port 8080.

## API

| Method | Path          | What it does                                   |
|--------|---------------|------------------------------------------------|
| GET    | /api/stocks   | Current prices                                 |
| GET    | /api/portfolio| Cash, holdings, total gain or loss             |
| GET    | /api/orders   | Order history, newest first                    |
| POST   | /api/orders   | `{ "symbol": "AAPL", "side": "BUY", "quantity": 10 }` |
| POST   | /api/reset    | Reset the account                              |

## Where to go next

- Replace `MarketService` with a real market-data provider.
- Replace the in-memory `TradingService` state with a database (Spring Data JPA + PostgreSQL).
- Add login so each user has their own account.
