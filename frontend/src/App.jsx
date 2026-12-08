import { useCallback, useEffect, useState } from "react";
import { api } from "./api";
import { money, signedMoney, signedPercent, tone, time } from "./format";

const POLL_MS = 3000;
const RESULT_POLL_MS = 300;
const RESULT_TIMEOUT_MS = 15000;

// Polls one order until the Kafka consumer has filled or rejected it (or we give up waiting).
async function waitForResult(id) {
  const deadline = Date.now() + RESULT_TIMEOUT_MS;
  let order;
  do {
    await new Promise((r) => setTimeout(r, RESULT_POLL_MS));
    order = await api.order(id);
  } while (order.status === "PENDING" && Date.now() < deadline);
  return order;
}

export default function App() {
  const [stocks, setStocks] = useState([]);
  const [portfolio, setPortfolio] = useState(null);
  const [orders, setOrders] = useState([]);
  const [selected, setSelected] = useState(null);
  const [offline, setOffline] = useState(false);

  const refresh = useCallback(async () => {
    try {
      const [s, p, o] = await Promise.all([api.stocks(), api.portfolio(), api.orders()]);
      setStocks(s);
      setPortfolio(p);
      setOrders(o);
      setOffline(false);
    } catch {
      setOffline(true);
    }
  }, []);

  useEffect(() => {
    refresh();
    const id = setInterval(refresh, POLL_MS);
    return () => clearInterval(id);
  }, [refresh]);

  const current = stocks.find((s) => s.symbol === selected) ?? stocks[0];

  async function handleReset() {
    if (!window.confirm("Reset your account to $100,000 cash and clear all orders?")) return;
    await api.reset();
    refresh();
  }

  return (
    <div className="page">
      <Summary portfolio={portfolio} onReset={handleReset} />

      {offline && (
        <p className="banner" role="alert">
          Can't reach the trading server. Start the Spring Boot backend on port 8080, then this
          page will reconnect on its own.
        </p>
      )}

      <main className="grid">
        <Market stocks={stocks} selected={current?.symbol} onSelect={setSelected} />
        <Ticket stock={current} portfolio={portfolio} onTraded={refresh} />
        <Positions positions={portfolio?.positions ?? []} onSelect={setSelected} />
        <Orders orders={orders} />
      </main>
    </div>
  );
}

function Summary({ portfolio, onReset }) {
  if (!portfolio) {
    return (
      <header className="summary">
        <h1>Stock Trading</h1>
      </header>
    );
  }
  const t = tone(portfolio.totalPnl);
  return (
    <header className="summary">
      <div>
        <h1>Stock Trading</h1>
        <p className="muted">Practice account with simulated prices</p>
      </div>
      <dl className="figures">
        <div>
          <dt>Account value</dt>
          <dd className="big">{money(portfolio.totalValue)}</dd>
        </div>
        <div>
          <dt>Total gain or loss</dt>
          <dd className={t}>
            {signedMoney(portfolio.totalPnl)} ({signedPercent(portfolio.totalPnlPercent)})
          </dd>
        </div>
        <div>
          <dt>Cash</dt>
          <dd>{money(portfolio.cash)}</dd>
        </div>
        <div>
          <dt>Invested</dt>
          <dd>{money(portfolio.positionsValue)}</dd>
        </div>
      </dl>
      <button className="link" onClick={onReset}>
        Reset account
      </button>
    </header>
  );
}

function Market({ stocks, selected, onSelect }) {
  return (
    <section className="panel market">
      <h2>Market</h2>
      {stocks.length === 0 ? (
        <p className="empty">Waiting for prices…</p>
      ) : (
        <table>
          <thead>
            <tr>
              <th>Symbol</th>
              <th>Company</th>
              <th className="num">Price</th>
              <th className="num">Change</th>
            </tr>
          </thead>
          <tbody>
            {stocks.map((s) => (
              <tr
                key={s.symbol}
                className={s.symbol === selected ? "selected" : ""}
                onClick={() => onSelect(s.symbol)}
              >
                <td>
                  <button className="row-btn" onClick={() => onSelect(s.symbol)}>
                    {s.symbol}
                  </button>
                </td>
                <td className="muted">{s.name}</td>
                <td className="num">{money(s.price)}</td>
                <td className={`num ${tone(s.change)}`}>
                  {signedMoney(s.change)} ({signedPercent(s.changePercent)})
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}

function Ticket({ stock, portfolio, onTraded }) {
  const [quantity, setQuantity] = useState("10");
  const [notice, setNotice] = useState(null);
  const [busy, setBusy] = useState(false);

  if (!stock) {
    return (
      <section className="panel ticket">
        <h2>Place an order</h2>
        <p className="empty">Choose a stock from the market list to start.</p>
      </section>
    );
  }

  const qty = Number.parseInt(quantity, 10);
  const validQty = Number.isInteger(qty) && qty > 0;
  const estimate = validQty ? stock.price * qty : 0;
  const owned = portfolio?.positions.find((p) => p.symbol === stock.symbol)?.quantity ?? 0;

  async function submit(side) {
    setBusy(true);
    try {
      // The backend queues the order on Kafka and answers right away with status PENDING.
      const queued = await api.placeOrder({ symbol: stock.symbol, side, quantity: qty });
      setNotice({ kind: "pending", text: `Order sent: ${side === "BUY" ? "buy" : "sell"} ${queued.quantity} ${queued.symbol}…` });
      await onTraded();

      const order = await waitForResult(queued.id);
      if (order.status === "FILLED") {
        const verb = side === "BUY" ? "Bought" : "Sold";
        setNotice({ kind: "ok", text: `${verb} ${order.quantity} ${order.symbol} at ${money(order.price)}.` });
      } else if (order.status === "REJECTED") {
        setNotice({ kind: "error", text: order.message ?? "The order was rejected." });
      } else {
        setNotice({ kind: "pending", text: "Your order is still in the queue. Check the order history for the result." });
      }
      await onTraded();
    } catch (e) {
      setNotice({ kind: "error", text: e.message });
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="panel ticket">
      <h2>Place an order</h2>
      <p className="ticket-name">
        <strong>{stock.symbol}</strong> <span className="muted">{stock.name}</span>
      </p>
      <p className="ticket-price">{money(stock.price)}</p>

      <label htmlFor="qty">Number of shares</label>
      <input
        id="qty"
        type="number"
        min="1"
        step="1"
        inputMode="numeric"
        value={quantity}
        onChange={(e) => {
          setQuantity(e.target.value);
          setNotice(null);
        }}
      />

      <dl className="ticket-facts">
        <div>
          <dt>Estimated cost</dt>
          <dd>{validQty ? money(estimate) : "—"}</dd>
        </div>
        <div>
          <dt>Cash available</dt>
          <dd>{portfolio ? money(portfolio.cash) : "—"}</dd>
        </div>
        <div>
          <dt>Shares you own</dt>
          <dd>{owned}</dd>
        </div>
      </dl>

      <div className="actions">
        <button className="buy" disabled={!validQty || busy} onClick={() => submit("BUY")}>
          Buy {validQty ? qty : ""}
        </button>
        <button className="sell" disabled={!validQty || busy || owned === 0} onClick={() => submit("SELL")}>
          Sell {validQty ? qty : ""}
        </button>
      </div>

      {notice && (
        <p className={`notice ${notice.kind}`} role={notice.kind === "error" ? "alert" : "status"}>
          {notice.text}
        </p>
      )}
    </section>
  );
}

function Positions({ positions, onSelect }) {
  return (
    <section className="panel">
      <h2>Your holdings</h2>
      {positions.length === 0 ? (
        <p className="empty">You don't own any stocks yet. Buy one from the market list.</p>
      ) : (
        <div className="scroll">
          <table>
            <thead>
              <tr>
                <th>Symbol</th>
                <th className="num">Shares</th>
                <th className="num">Avg cost</th>
                <th className="num">Price</th>
                <th className="num">Value</th>
                <th className="num">Gain or loss</th>
              </tr>
            </thead>
            <tbody>
              {positions.map((p) => (
                <tr key={p.symbol}>
                  <td>
                    <button className="row-btn" onClick={() => onSelect(p.symbol)}>
                      {p.symbol}
                    </button>
                  </td>
                  <td className="num">{p.quantity}</td>
                  <td className="num">{money(p.averageCost)}</td>
                  <td className="num">{money(p.currentPrice)}</td>
                  <td className="num">{money(p.marketValue)}</td>
                  <td className={`num ${tone(p.unrealizedPnl)}`}>{signedMoney(p.unrealizedPnl)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}

function Orders({ orders }) {
  return (
    <section className="panel">
      <h2>Order history</h2>
      {orders.length === 0 ? (
        <p className="empty">Orders you place will show up here.</p>
      ) : (
        <div className="scroll">
          <table>
            <thead>
              <tr>
                <th>Time</th>
                <th>Order</th>
                <th className="num">Price</th>
                <th className="num">Total</th>
              </tr>
            </thead>
            <tbody>
              {orders.map((o) => (
                <tr key={o.id} className={o.status === "FILLED" ? "" : "muted"} title={o.message ?? ""}>
                  <td className="muted">{time(o.timestamp)}</td>
                  <td>
                    {o.status === "FILLED" ? (
                      <span className={o.side === "BUY" ? "gain" : "loss"}>
                        {o.side === "BUY" ? "Bought" : "Sold"}
                      </span>
                    ) : (
                      <span>{o.side === "BUY" ? "Buy" : "Sell"}</span>
                    )}{" "}
                    {o.quantity} {o.symbol}
                    {o.status !== "FILLED" && (
                      <span className={`status ${o.status.toLowerCase()}`}>
                        {o.status === "PENDING" ? "Queued" : "Rejected"}
                      </span>
                    )}
                  </td>
                  <td className="num">{o.price == null ? "—" : money(o.price)}</td>
                  <td className="num">{o.total == null ? "—" : money(o.total)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}
