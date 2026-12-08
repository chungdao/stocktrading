package com.example.stocktrading;

import com.example.stocktrading.controller.TradingController;
import com.example.stocktrading.messaging.OrderEvent;
import com.example.stocktrading.model.Order;
import com.example.stocktrading.model.OrderRequest;
import com.example.stocktrading.model.OrderStatus;
import com.example.stocktrading.model.Side;
import com.example.stocktrading.outbox.OutboxEvent;
import com.example.stocktrading.outbox.OutboxRepository;
import com.example.stocktrading.service.TradingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/** End to end: REST controller -> PostgreSQL + outbox -> relay -> Kafka -> consumer -> PostgreSQL. */
@SpringBootTest(properties = "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}")
@EmbeddedKafka(partitions = 3, topics = "orders")
class OrderFlowTest {

    // Started once per JVM (not per class) so it outlives the cached Spring context; Testcontainers removes it at exit.
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    static {
        postgres.start();
    }

    @Autowired TradingController controller;
    @Autowired TradingService trading;
    @Autowired OutboxRepository outbox;

    @BeforeEach
    void reset() {
        trading.reset();
    }

    @Test
    void buyIsSavedWithOutboxRowPublishedAndFilled() {
        Order pending = controller.placeOrder(new OrderRequest("aapl", Side.BUY, 5));
        assertThat(pending.status()).isEqualTo(OrderStatus.PENDING);
        assertThat(pending.symbol()).isEqualTo("AAPL");

        // The outbox row was written in the same transaction as the order.
        List<OutboxEvent> rows = outbox.findByAggregateTypeAndAggregateId("Order", String.valueOf(pending.id()));
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getMessageKey()).isEqualTo(TradingService.ACCOUNT_ID);

        Order done = awaitDone(pending.id());
        assertThat(done.status()).isEqualTo(OrderStatus.FILLED);
        assertThat(done.total()).isPositive();
        assertThat(trading.portfolio().positions()).hasSize(1);

        OutboxEvent published = await(() -> outbox.findById(rows.get(0).getId())
                .filter(e -> e.getPublishedAt() != null).orElse(null));
        assertThat(published.getPublishedAt()).isNotNull();
    }

    @Test
    void sellWithoutSharesIsRejected() {
        Order pending = controller.placeOrder(new OrderRequest("MSFT", Side.SELL, 1));
        Order done = awaitDone(pending.id());
        assertThat(done.status()).isEqualTo(OrderStatus.REJECTED);
        assertThat(done.message()).contains("You own 0 shares");
    }

    @Test
    void ordersRunInTheOrderTheyWerePlaced() {
        // The SELL only succeeds if the BUY before it was executed first.
        controller.placeOrder(new OrderRequest("NVDA", Side.BUY, 3));
        Order sell = controller.placeOrder(new OrderRequest("NVDA", Side.SELL, 3));
        assertThat(awaitDone(sell.id()).status()).isEqualTo(OrderStatus.FILLED);
    }

    @Test
    void redeliveredMessageDoesNotTradeTwice() {
        Order buy = controller.placeOrder(new OrderRequest("TSLA", Side.BUY, 2));
        assertThat(awaitDone(buy.id()).status()).isEqualTo(OrderStatus.FILLED);
        double cashAfterFirst = trading.portfolio().cash();

        // Simulate Kafka delivering the same message again.
        trading.execute(new OrderEvent(buy.id(), TradingService.ACCOUNT_ID, "TSLA", Side.BUY, 2));

        assertThat(trading.portfolio().cash()).isEqualTo(cashAfterFirst);
        assertThat(trading.portfolio().positions().get(0).quantity()).isEqualTo(2);
    }

    private Order awaitDone(long id) {
        return await(() -> {
            Order o = controller.order(id);
            return o.status() == OrderStatus.PENDING ? null : o;
        });
    }

    private static <T> T await(Supplier<T> check) {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
        while (Instant.now().isBefore(deadline)) {
            T value = check.get();
            if (value != null) return value;
            try { Thread.sleep(50); } catch (InterruptedException e) { throw new RuntimeException(e); }
        }
        throw new AssertionError("Condition not met within 30s");
    }
}
