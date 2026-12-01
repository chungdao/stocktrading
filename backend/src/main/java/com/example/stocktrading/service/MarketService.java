package com.example.stocktrading.service;

import com.example.stocktrading.model.Stock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simulated market. Prices drift randomly every few seconds.
 * Swap this class for a real market-data provider when you are ready.
 */
@Service
public class MarketService {

    private final Map<String, Stock> stocks = new ConcurrentHashMap<>();
    private final Random random = new Random();

    public MarketService() {
        seed("AAPL", "Apple Inc.", 230.00);
        seed("MSFT", "Microsoft Corp.", 425.00);
        seed("GOOGL", "Alphabet Inc.", 175.00);
        seed("AMZN", "Amazon.com Inc.", 200.00);
        seed("TSLA", "Tesla Inc.", 340.00);
        seed("NVDA", "NVIDIA Corp.", 140.00);
        seed("SHOP", "Shopify Inc.", 110.00);
        seed("RY", "Royal Bank of Canada", 125.00);
    }

    private void seed(String symbol, String name, double price) {
        stocks.put(symbol, Stock.of(symbol, name, price, price));
    }

    @Scheduled(fixedRate = 3000)
    public void tick() {
        stocks.replaceAll((symbol, s) -> {
            double move = 1 + random.nextGaussian() * 0.004;
            double next = Math.max(1.0, Math.round(s.price() * move * 100.0) / 100.0);
            return Stock.of(s.symbol(), s.name(), next, s.previousClose());
        });
    }

    public List<Stock> all() {
        return stocks.values().stream()
                .sorted(Comparator.comparing(Stock::symbol))
                .toList();
    }

    public Optional<Stock> find(String symbol) {
        return Optional.ofNullable(stocks.get(symbol));
    }
}
