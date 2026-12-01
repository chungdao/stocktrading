package com.example.stocktrading.model;

import java.util.List;

public record Portfolio(double cash, double positionsValue, double totalValue,
                        double startingCash, double totalPnl, double totalPnlPercent,
                        List<Position> positions) {
}
