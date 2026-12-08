package com.example.stocktrading.service;

import com.example.stocktrading.messaging.OrderEvent;
import com.example.stocktrading.model.Order;
import com.example.stocktrading.model.OrderRequest;
import com.example.stocktrading.model.OrderStatus;
import com.example.stocktrading.model.Portfolio;
import com.example.stocktrading.model.Position;
import com.example.stocktrading.model.Side;
import com.example.stocktrading.model.Stock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * In-memory paper-trading account. Data resets when the server restarts.
 *
 * Orders are handled in two steps:
 *  1. {@link #submit} - called by the HTTP request. Cheap: records a PENDING order.
 *  2. {@link #execute} - called by the Kafka consumer. Checks cash/shares and fills or rejects.
 */
@Service
public class TradingService {

    private static final Logger log = LoggerFactory.getLogger(TradingService.class);
    static final double STARTING_CASH = 100_000.00;

    private final MarketService market;
    private final Map<String, Holding> holdings = new LinkedHashMap<>();
    /** Insertion order = submission order. */
    private final Map<Long, Order> orders = new LinkedHashMap<>();
    private final AtomicLong ids = new AtomicLong();
    private double cash = STARTING_CASH;

    public TradingService(MarketService market) {
        this.market = market;
    }

    /** Step 1: validate the request and record it as PENDING. */
    public synchronized Order submit(OrderRequest req) {
        String symbol = req.symbol().trim().toUpperCase();
        if (market.find(symbol).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown symbol: " + symbol);
        }
        Order order = Order.pending(ids.incrementAndGet(), symbol, req.side(), req.quantity());
        orders.put(order.id(), order);
        return order;
    }

    /** Step 2: run by the Kafka consumer. Safe to call twice for the same order. */
    public synchronized void execute(OrderEvent event) {
        Order order = orders.get(event.orderId());
        if (order == null || order.status() != OrderStatus.PENDING) {
            // Already handled (Kafka redelivery) or the account was reset meanwhile.
            log.debug("Skipping order {}", event.orderId());
            return;
        }

        Optional<Stock> found = market.find(order.symbol());
        if (found.isEmpty()) {
            orders.put(order.id(), order.rejected("Unknown symbol: " + order.symbol()));
            return;
        }
        Stock stock = found.get();
        double total = round2(stock.price() * order.quantity());

        if (order.side() == Side.BUY) {
            if (total > cash) {
                orders.put(order.id(), order.rejected(
                        "Not enough cash. This order costs " + total + " but you have " + cash + "."));
                return;
            }
            cash = round2(cash - total);
            holdings.computeIfAbsent(order.symbol(), s -> new Holding()).add(order.quantity(), total);
        } else {
            Holding h = holdings.get(order.symbol());
            int owned = h == null ? 0 : h.quantity;
            if (owned < order.quantity()) {
                orders.put(order.id(), order.rejected("You own " + owned + " shares of " + order.symbol()
                        + ", so you can't sell " + order.quantity() + "."));
                return;
            }
            h.remove(order.quantity());
            if (h.quantity == 0) holdings.remove(order.symbol());
            cash = round2(cash + total);
        }
        orders.put(order.id(), order.filled(stock.price(), total));
    }

    /** Marks a still-pending order as rejected, e.g. when it couldn't be published to Kafka. */
    public synchronized void reject(long id, String reason) {
        Order order = orders.get(id);
        if (order != null && order.status() == OrderStatus.PENDING) {
            orders.put(id, order.rejected(reason));
        }
    }

    public synchronized Optional<Order> order(long id) {
        return Optional.ofNullable(orders.get(id));
    }

    public synchronized Portfolio portfolio() {
        List<Position> positions = new ArrayList<>();
        double positionsValue = 0;
        for (Map.Entry<String, Holding> e : holdings.entrySet()) {
            Stock s = market.find(e.getKey()).orElseThrow();
            Holding h = e.getValue();
            double value = round2(s.price() * h.quantity);
            double avg = round2(h.cost / h.quantity);
            positions.add(new Position(s.symbol(), s.name(), h.quantity, avg,
                    s.price(), value, round2(value - h.cost)));
            positionsValue += value;
        }
        positionsValue = round2(positionsValue);
        double totalValue = round2(cash + positionsValue);
        double pnl = round2(totalValue - STARTING_CASH);
        double pnlPct = round2(pnl / STARTING_CASH * 100);
        return new Portfolio(cash, positionsValue, totalValue, STARTING_CASH, pnl, pnlPct, positions);
    }

    /** Newest first. */
    public synchronized List<Order> orders() {
        List<Order> list = new ArrayList<>(orders.values());
        Collections.reverse(list);
        return list;
    }

    public synchronized void reset() {
        cash = STARTING_CASH;
        holdings.clear();
        orders.clear();
        // ids are not reset, so messages still in Kafka can't match a new order.
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static class Holding {
        int quantity;
        double cost;

        void add(int qty, double total) {
            quantity += qty;
            cost += total;
        }

        void remove(int qty) {
            double avg = cost / quantity;
            cost -= avg * qty;
            quantity -= qty;
        }
    }
}
