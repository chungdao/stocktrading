package com.example.stocktrading.messaging;

import com.example.stocktrading.model.Order;
import com.example.stocktrading.service.TradingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Publishes accepted orders to Kafka so the HTTP request can return right away. */
@Component
public class OrderProducer {

    private static final Logger log = LoggerFactory.getLogger(OrderProducer.class);
    private static final String QUEUE_ERROR = "The order queue is unavailable. Please try again.";

    /**
     * Kafka keeps order within a partition, and orders for the same account must run in the
     * order they were placed (a SELL can depend on an earlier BUY). There is one shared account
     * today, so every message uses the same key. Once users log in, use the account id here.
     */
    static final String ACCOUNT_KEY = "default-account";

    private final KafkaTemplate<String, OrderEvent> kafka;
    private final TradingService trading;
    private final String topic;

    public OrderProducer(KafkaTemplate<String, OrderEvent> kafka, TradingService trading,
                         @Value("${app.kafka.orders-topic}") String topic) {
        this.kafka = kafka;
        this.trading = trading;
        this.topic = topic;
    }

    public void publish(Order order) {
        try {
            kafka.send(topic, ACCOUNT_KEY, OrderEvent.of(order)).whenComplete((result, ex) -> {
                if (ex != null) {
                    log.error("Failed to publish order {}", order.id(), ex);
                    trading.reject(order.id(), QUEUE_ERROR);
                }
            });
        } catch (RuntimeException ex) {
            // send() throws directly when it can't reach the broker within max.block.ms
            log.error("Failed to publish order {}", order.id(), ex);
            trading.reject(order.id(), QUEUE_ERROR);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, QUEUE_ERROR, ex);
        }
    }
}
