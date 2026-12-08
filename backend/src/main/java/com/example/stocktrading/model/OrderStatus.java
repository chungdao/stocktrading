package com.example.stocktrading.model;

/** Lifecycle of an order that goes through Kafka. */
public enum OrderStatus {
    /** Saved by the API and queued for Kafka, not executed yet. */
    PENDING,
    /** Executed by the trading engine. */
    FILLED,
    /** The trading engine refused it, see {@code message}. */
    REJECTED
}
