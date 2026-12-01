package com.example.stocktrading.model;

import java.time.Instant;

public record Order(long id, String symbol, Side side, int quantity,
                    double price, double total, Instant timestamp) {
}
