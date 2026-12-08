package com.example.stocktrading.messaging;

import com.example.stocktrading.model.Order;
import com.example.stocktrading.model.Side;

/** The message published to the Kafka orders topic. */
public record OrderEvent(long orderId, String symbol, Side side, int quantity) {

    public static OrderEvent of(Order order) {
        return new OrderEvent(order.id(), order.symbol(), order.side(), order.quantity());
    }
}
