package com.example.stocktrading.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Entity
@Table(name = "holdings")
public class HoldingEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "account_id", nullable = false)
    private String accountId;

    @Column(nullable = false)
    private String symbol;

    @Column(nullable = false)
    private int quantity;

    /** Total amount paid for the shares still held. */
    @Column(nullable = false)
    private BigDecimal cost;

    protected HoldingEntity() {
    }

    public HoldingEntity(String accountId, String symbol) {
        this.accountId = accountId;
        this.symbol = symbol;
        this.quantity = 0;
        this.cost = BigDecimal.ZERO;
    }

    public void add(int qty, BigDecimal total) {
        quantity += qty;
        cost = cost.add(total);
    }

    /** Removes shares at the average cost. */
    public void remove(int qty) {
        BigDecimal avg = cost.divide(BigDecimal.valueOf(quantity), 10, RoundingMode.HALF_EVEN);
        cost = cost.subtract(avg.multiply(BigDecimal.valueOf(qty))).setScale(2, RoundingMode.HALF_EVEN);
        quantity -= qty;
    }

    public String getSymbol() { return symbol; }
    public int getQuantity() { return quantity; }
    public BigDecimal getCost() { return cost; }
}
