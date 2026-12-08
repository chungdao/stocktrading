package com.example.stocktrading.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Publishes outbox rows to Kafka (the "message relay" in the transactional outbox pattern).
 *
 * Delivery is at-least-once: if the app crashes after Kafka accepted a message but before the
 * row is marked published, the message is sent again on the next run. Consumers must therefore
 * be idempotent (see TradingService.execute).
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final long RELAY_LOCK_KEY = 0x0B0C_5EADL;
    private static final long SEND_TIMEOUT_SECONDS = 10;

    private final OutboxRepository outbox;
    private final KafkaTemplate<String, String> kafka;
    private final int batchSize;
    private final Duration retention;

    public OutboxRelay(OutboxRepository outbox, KafkaTemplate<String, String> kafka,
                       @Value("${app.outbox.batch-size}") int batchSize,
                       @Value("${app.outbox.retention}") Duration retention) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.batchSize = batchSize;
        this.retention = retention;
    }

    @Scheduled(fixedDelayString = "${app.outbox.poll-interval-ms}")
    @Transactional
    public void publishPending() {
        if (!outbox.tryRelayLock(RELAY_LOCK_KEY)) {
            return; // another instance is relaying right now
        }
        List<OutboxEvent> batch = outbox.findUnpublished(batchSize);
        if (batch.isEmpty()) return;

        // Send the whole batch, then wait. The idempotent producer keeps per-partition order.
        List<CompletableFuture<SendResult<String, String>>> sends = new ArrayList<>();
        for (OutboxEvent e : batch) {
            try {
                sends.add(kafka.send(e.getTopic(), e.getMessageKey(), e.getPayload()));
            } catch (RuntimeException ex) {
                // send() throws directly when the broker can't be reached within max.block.ms
                sends.add(CompletableFuture.failedFuture(ex));
            }
        }

        int published = 0;
        for (int i = 0; i < batch.size(); i++) {
            OutboxEvent e = batch.get(i);
            try {
                sends.get(i).get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                e.markPublished();
                published++;
            } catch (Exception ex) {
                // Stop at the first failure so later rows are never published ahead of this one.
                Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                e.markFailed(cause.toString());
                log.warn("Outbox row {} not published (attempt {}): {}", e.getId(), e.getAttempts(), cause.toString());
                break;
            }
        }
        if (published > 0) log.debug("Published {} outbox rows", published);
    }

    /** Keeps the table small. Published rows are only needed for troubleshooting. */
    @Scheduled(fixedDelay = 1, timeUnit = TimeUnit.HOURS)
    @Transactional
    public void deleteOldPublished() {
        int deleted = outbox.deletePublishedBefore(Instant.now().minus(retention));
        if (deleted > 0) log.info("Deleted {} published outbox rows", deleted);
    }
}
