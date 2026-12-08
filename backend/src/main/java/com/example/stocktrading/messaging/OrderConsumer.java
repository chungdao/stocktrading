package com.example.stocktrading.messaging;

import com.example.stocktrading.service.TradingService;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** The trading engine: reads orders from Kafka and executes them one at a time. */
@Component
public class OrderConsumer {

    private final TradingService trading;

    public OrderConsumer(TradingService trading) {
        this.trading = trading;
    }

    @KafkaListener(topics = "${app.kafka.orders-topic}")
    public void onOrder(OrderEvent event) {
        trading.execute(event);
    }
}
