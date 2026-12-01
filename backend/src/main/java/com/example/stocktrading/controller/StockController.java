package com.example.stocktrading.controller;

import com.example.stocktrading.model.Stock;
import com.example.stocktrading.service.MarketService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/stocks")
public class StockController {

    private final MarketService market;

    public StockController(MarketService market) {
        this.market = market;
    }

    @GetMapping
    public List<Stock> list() {
        return market.all();
    }
}
