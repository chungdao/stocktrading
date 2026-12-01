package com.example.stocktrading.model;

public record Stock(String symbol, String name, double price, double previousClose,
                    double change, double changePercent) {

    public static Stock of(String symbol, String name, double price, double previousClose) {
        double change = round2(price - previousClose);
        double pct = previousClose == 0 ? 0 : round2(change / previousClose * 100);
        return new Stock(symbol, name, price, previousClose, change, pct);
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
