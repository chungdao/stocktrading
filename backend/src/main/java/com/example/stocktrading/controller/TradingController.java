package com.example.stocktrading.controller;

import com.example.stocktrading.model.Order;
import com.example.stocktrading.model.OrderRequest;
import com.example.stocktrading.model.Portfolio;
import com.example.stocktrading.service.TradingService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api")
public class TradingController {

    private final TradingService trading;

    public TradingController(TradingService trading) {
        this.trading = trading;
    }

    @GetMapping("/portfolio")
    public Portfolio portfolio() {
        return trading.portfolio();
    }

    @GetMapping("/orders")
    public List<Order> orders() {
        return trading.orders();
    }

    @GetMapping("/orders/{id}")
    public Order order(@PathVariable long id) {
        return trading.order(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Order " + id + " not found"));
    }

    /**
     * Saves the order (status PENDING) together with an outbox message and returns immediately.
     * The outbox relay publishes it to Kafka; poll GET /api/orders/{id} for FILLED or REJECTED.
     * This never calls Kafka, so it keeps working while the broker is down.
     */
    @PostMapping("/orders")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Order placeOrder(@Valid @RequestBody OrderRequest request) {
        return trading.submit(request);
    }

    @PostMapping("/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reset() {
        trading.reset();
    }
}
