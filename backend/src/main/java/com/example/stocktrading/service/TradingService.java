package com.example.stocktrading.service;

import com.example.stocktrading.model.Order;
import com.example.stocktrading.model.OrderRequest;
import com.example.stocktrading.model.Portfolio;
import com.example.stocktrading.model.Position;
import com.example.stocktrading.model.Side;
import com.example.stocktrading.model.Stock;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** In-memory paper-trading account. Data resets when the server restarts. */
@Service
public class TradingService {

    static final double STARTING_CASH = 100_000.00;

    private final MarketService market;
    private final Map<String, Holding> holdings = new LinkedHashMap<>();
    private final List<Order> orders = new ArrayList<>();
    private final AtomicLong ids = new AtomicLong();
    private double cash = STARTING_CASH;

    public TradingService(MarketService market) {
        this.market = market;
    }

    public synchronized Order place(OrderRequest req) {
        String symbol = req.symbol().trim().toUpperCase();
        Stock stock = market.find(symbol).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown symbol: " + symbol));

        double total = round2(stock.price() * req.quantity());

        if (req.side() == Side.BUY) {
            if (total > cash) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Not enough cash. This order costs " + total + " but you have " + cash + ".");
            }
            cash = round2(cash - total);
            holdings.computeIfAbsent(symbol, s -> new Holding()).add(req.quantity(), total);
        } else {
            Holding h = holdings.get(symbol);
            int owned = h == null ? 0 : h.quantity;
            if (owned < req.quantity()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "You own " + owned + " shares of " + symbol + ", so you can't sell " + req.quantity() + ".");
            }
            h.remove(req.quantity());
            if (h.quantity == 0) holdings.remove(symbol);
            cash = round2(cash + total);
        }

        Order order = new Order(ids.incrementAndGet(), symbol, req.side(), req.quantity(),
                stock.price(), total, Instant.now());
        orders.add(0, order);
        return order;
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

    public synchronized List<Order> orders() {
        return List.copyOf(orders);
    }

    public synchronized void reset() {
        cash = STARTING_CASH;
        holdings.clear();
        orders.clear();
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
