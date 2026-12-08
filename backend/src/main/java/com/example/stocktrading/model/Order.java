package com.example.stocktrading.model;

import java.time.Instant;

/**
 * An order and its current state, as returned by the API.
 * {@code price} and {@code total} are null until the order is FILLED.
 * {@code message} explains why an order was REJECTED.
 */
public record Order(long id, String symbol, Side side, int quantity,
                    Double price, Double total, OrderStatus status, String message,
                    Instant timestamp) {
}
