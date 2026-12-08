package com.example.stocktrading.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;

@Entity
@Table(name = "accounts")
public class AccountEntity {

    @Id
    private String id;

    @Column(nullable = false)
    private BigDecimal cash;

    @Column(name = "starting_cash", nullable = false)
    private BigDecimal startingCash;

    protected AccountEntity() {
    }

    public String getId() { return id; }
    public BigDecimal getCash() { return cash; }
    public BigDecimal getStartingCash() { return startingCash; }

    public void setCash(BigDecimal cash) { this.cash = cash; }
}
