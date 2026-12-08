package com.example.stocktrading.messaging;

import com.example.stocktrading.model.Side;

/** The message published to the Kafka orders topic (as JSON, via the outbox). */
public record OrderEvent(long orderId, String accountId, String symbol, Side side, int quantity) {
}
