package com.example.stocktrading.model;

/** Lifecycle of an order that goes through Kafka. */
public enum OrderStatus {
    /** Accepted by the API and published to Kafka, not executed yet. */
    PENDING,
    /** Executed by the trading engine. */
    FILLED,
    /** The trading engine (or the queue) refused it, see {@code message}. */
    REJECTED
}
