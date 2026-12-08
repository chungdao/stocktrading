package com.example.stocktrading.persistence;

import com.example.stocktrading.model.Order;
import com.example.stocktrading.model.OrderStatus;
import com.example.stocktrading.model.Side;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "orders")
public class OrderEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "account_id", nullable = false)
    private String accountId;

    @Column(nullable = false)
    private String symbol;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Side side;

    @Column(nullable = false)
    private int quantity;

    private BigDecimal price;
    private BigDecimal total;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OrderStatus status;

    private String message;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected OrderEntity() {
    }

    public static OrderEntity pending(String accountId, String symbol, Side side, int quantity) {
        OrderEntity o = new OrderEntity();
        o.accountId = accountId;
        o.symbol = symbol;
        o.side = side;
        o.quantity = quantity;
        o.status = OrderStatus.PENDING;
        o.createdAt = Instant.now();
        o.updatedAt = o.createdAt;
        return o;
    }

    public void fill(BigDecimal price, BigDecimal total) {
        this.price = price;
        this.total = total;
        this.status = OrderStatus.FILLED;
        this.updatedAt = Instant.now();
    }

    public void reject(String reason) {
        this.message = reason;
        this.status = OrderStatus.REJECTED;
        this.updatedAt = Instant.now();
    }

    public Order toApi() {
        return new Order(id, symbol, side, quantity,
                price == null ? null : price.doubleValue(),
                total == null ? null : total.doubleValue(),
                status, message, createdAt);
    }

    public Long getId() { return id; }
    public String getAccountId() { return accountId; }
    public String getSymbol() { return symbol; }
    public Side getSide() { return side; }
    public int getQuantity() { return quantity; }
    public OrderStatus getStatus() { return status; }
}
