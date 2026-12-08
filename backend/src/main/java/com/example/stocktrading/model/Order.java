package com.example.stocktrading.model;

import java.time.Instant;

/**
 * An order and its current state.
 * {@code price} and {@code total} are null until the order is FILLED.
 * {@code message} explains why an order was REJECTED.
 */
public record Order(long id, String symbol, Side side, int quantity,
                    Double price, Double total, OrderStatus status, String message,
                    Instant timestamp) {

    public static Order pending(long id, String symbol, Side side, int quantity) {
        return new Order(id, symbol, side, quantity, null, null, OrderStatus.PENDING, null, Instant.now());
    }

    public Order filled(double price, double total) {
        return new Order(id, symbol, side, quantity, price, total, OrderStatus.FILLED, null, timestamp);
    }

    public Order rejected(String reason) {
        return new Order(id, symbol, side, quantity, null, null, OrderStatus.REJECTED, reason, timestamp);
    }
}
