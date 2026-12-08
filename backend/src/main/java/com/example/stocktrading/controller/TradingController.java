package com.example.stocktrading.controller;

import com.example.stocktrading.messaging.OrderProducer;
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
    private final OrderProducer producer;

    public TradingController(TradingService trading, OrderProducer producer) {
        this.trading = trading;
        this.producer = producer;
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
     * Queues the order on Kafka and returns immediately with status PENDING.
     * Poll GET /api/orders/{id} to see whether it was FILLED or REJECTED.
     */
    @PostMapping("/orders")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Order placeOrder(@Valid @RequestBody OrderRequest request) {
        Order order = trading.submit(request);
        producer.publish(order);
        return order;
    }

    @PostMapping("/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reset() {
        trading.reset();
    }
}
