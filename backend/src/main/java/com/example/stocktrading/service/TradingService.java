package com.example.stocktrading.service;

import com.example.stocktrading.messaging.OrderEvent;
import com.example.stocktrading.model.Order;
import com.example.stocktrading.model.OrderRequest;
import com.example.stocktrading.model.OrderStatus;
import com.example.stocktrading.model.Portfolio;
import com.example.stocktrading.model.Position;
import com.example.stocktrading.model.Side;
import com.example.stocktrading.model.Stock;
import com.example.stocktrading.outbox.OutboxEvent;
import com.example.stocktrading.outbox.OutboxRepository;
import com.example.stocktrading.persistence.AccountEntity;
import com.example.stocktrading.persistence.AccountRepository;
import com.example.stocktrading.persistence.HoldingEntity;
import com.example.stocktrading.persistence.HoldingRepository;
import com.example.stocktrading.persistence.OrderEntity;
import com.example.stocktrading.persistence.OrderRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Paper-trading account stored in PostgreSQL.
 *
 * Orders are handled in two steps:
 *  1. {@link #submit} - called by the HTTP request. Saves a PENDING order and an outbox row
 *     in ONE transaction, so an order is never saved without its message (or the other way round).
 *  2. {@link #execute} - called by the Kafka consumer. Checks cash/shares and fills or rejects.
 */
@Service
public class TradingService {

    private static final Logger log = LoggerFactory.getLogger(TradingService.class);

    /**
     * There is one shared account until login is added. It is also the Kafka message key, so all
     * orders of an account land on the same partition and run in the order they were placed.
     */
    public static final String ACCOUNT_ID = "default-account";

    private final MarketService market;
    private final AccountRepository accounts;
    private final HoldingRepository holdings;
    private final OrderRepository orders;
    private final OutboxRepository outbox;
    private final ObjectMapper json;
    private final String ordersTopic;

    public TradingService(MarketService market, AccountRepository accounts, HoldingRepository holdings,
                          OrderRepository orders, OutboxRepository outbox, ObjectMapper json,
                          @Value("${app.kafka.orders-topic}") String ordersTopic) {
        this.market = market;
        this.accounts = accounts;
        this.holdings = holdings;
        this.orders = orders;
        this.outbox = outbox;
        this.json = json;
        this.ordersTopic = ordersTopic;
    }

    /** Step 1: validate, then save the order and its outbox message atomically. */
    @Transactional
    public Order submit(OrderRequest req) {
        String symbol = req.symbol().trim().toUpperCase();
        if (market.find(symbol).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown symbol: " + symbol);
        }
        OrderEntity order = orders.save(OrderEntity.pending(ACCOUNT_ID, symbol, req.side(), req.quantity()));

        OrderEvent event = new OrderEvent(order.getId(), ACCOUNT_ID, symbol, req.side(), req.quantity());
        outbox.save(new OutboxEvent("Order", String.valueOf(order.getId()), ordersTopic, ACCOUNT_ID, toJson(event)));
        return order.toApi();
    }

    /** Step 2: run by the Kafka consumer. Idempotent: a redelivered message changes nothing. */
    @Transactional
    public void execute(OrderEvent event) {
        // Lock the account row first: trades on one account are serialized even with several consumers.
        Optional<AccountEntity> lockedAccount = accounts.findForUpdate(event.accountId());
        if (lockedAccount.isEmpty()) {
            log.warn("Skipping order {}: unknown account {}", event.orderId(), event.accountId());
            return;
        }
        AccountEntity account = lockedAccount.get();

        OrderEntity order = orders.findById(event.orderId()).orElse(null);
        if (order == null || order.getStatus() != OrderStatus.PENDING) {
            // Already handled (Kafka redelivery) or the account was reset meanwhile.
            log.debug("Skipping order {}", event.orderId());
            return;
        }

        Optional<Stock> found = market.find(order.getSymbol());
        if (found.isEmpty()) {
            order.reject("Unknown symbol: " + order.getSymbol());
            return;
        }
        BigDecimal price = money(found.get().price());
        BigDecimal total = money(price.multiply(BigDecimal.valueOf(order.getQuantity())));

        if (order.getSide() == Side.BUY) {
            if (total.compareTo(account.getCash()) > 0) {
                order.reject("Not enough cash. This order costs " + total + " but you have " + account.getCash() + ".");
                return;
            }
            account.setCash(account.getCash().subtract(total));
            HoldingEntity h = holdings.findByAccountIdAndSymbol(account.getId(), order.getSymbol())
                    .orElseGet(() -> new HoldingEntity(account.getId(), order.getSymbol()));
            h.add(order.getQuantity(), total);
            holdings.save(h);
        } else {
            Optional<HoldingEntity> held = holdings.findByAccountIdAndSymbol(account.getId(), order.getSymbol());
            int owned = held.map(HoldingEntity::getQuantity).orElse(0);
            if (owned < order.getQuantity()) {
                order.reject("You own " + owned + " shares of " + order.getSymbol()
                        + ", so you can't sell " + order.getQuantity() + ".");
                return;
            }
            HoldingEntity h = held.get();
            h.remove(order.getQuantity());
            if (h.getQuantity() == 0) holdings.delete(h);
            account.setCash(account.getCash().add(total));
        }
        order.fill(price, total);
    }

    @Transactional(readOnly = true)
    public Optional<Order> order(long id) {
        return orders.findById(id).map(OrderEntity::toApi);
    }

    @Transactional(readOnly = true)
    public Portfolio portfolio() {
        AccountEntity account = accounts.findById(ACCOUNT_ID).orElseThrow();
        List<Position> positions = new ArrayList<>();
        BigDecimal positionsValue = BigDecimal.ZERO;
        for (HoldingEntity h : holdings.findByAccountIdOrderBySymbol(ACCOUNT_ID)) {
            Stock s = market.find(h.getSymbol()).orElseThrow();
            BigDecimal price = money(s.price());
            BigDecimal value = money(price.multiply(BigDecimal.valueOf(h.getQuantity())));
            BigDecimal avg = h.getCost().divide(BigDecimal.valueOf(h.getQuantity()), 2, RoundingMode.HALF_EVEN);
            positions.add(new Position(s.symbol(), s.name(), h.getQuantity(), avg.doubleValue(),
                    price.doubleValue(), value.doubleValue(), value.subtract(h.getCost()).doubleValue()));
            positionsValue = positionsValue.add(value);
        }
        BigDecimal start = account.getStartingCash();
        BigDecimal totalValue = account.getCash().add(positionsValue);
        BigDecimal pnl = totalValue.subtract(start);
        BigDecimal pnlPct = pnl.multiply(BigDecimal.valueOf(100)).divide(start, 2, RoundingMode.HALF_EVEN);
        return new Portfolio(account.getCash().doubleValue(), positionsValue.doubleValue(), totalValue.doubleValue(),
                start.doubleValue(), pnl.doubleValue(), pnlPct.doubleValue(), positions);
    }

    /** Newest first (latest 200). */
    @Transactional(readOnly = true)
    public List<Order> orders() {
        return orders.findTop200ByAccountIdOrderByIdDesc(ACCOUNT_ID).stream().map(OrderEntity::toApi).toList();
    }

    @Transactional
    public void reset() {
        AccountEntity account = accounts.findForUpdate(ACCOUNT_ID).orElseThrow();
        holdings.deleteByAccountId(ACCOUNT_ID);
        orders.deleteByAccountId(ACCOUNT_ID);
        account.setCash(account.getStartingCash());
        // Order ids come from a sequence and are never reused, so messages still on their way
        // through the outbox/Kafka can't match a new order; the consumer just skips them.
    }

    private String toJson(OrderEvent event) {
        try {
            return json.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize " + event, e);
        }
    }

    private static BigDecimal money(double v) {
        return money(BigDecimal.valueOf(v));
    }

    private static BigDecimal money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_EVEN);
    }
}
