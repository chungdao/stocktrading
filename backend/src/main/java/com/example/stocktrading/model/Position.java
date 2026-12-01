package com.example.stocktrading.model;

public record Position(String symbol, String name, int quantity, double averageCost,
                       double currentPrice, double marketValue, double unrealizedPnl) {
}
