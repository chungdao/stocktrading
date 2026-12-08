package com.example.stocktrading;

import com.example.stocktrading.controller.TradingController;
import com.example.stocktrading.model.Order;
import com.example.stocktrading.model.OrderRequest;
import com.example.stocktrading.model.OrderStatus;
import com.example.stocktrading.model.Side;
import com.example.stocktrading.service.TradingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.test.context.EmbeddedKafka;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}")
@EmbeddedKafka(partitions = 3, topics = "orders")
class OrderFlowTest {

    @Autowired TradingController controller;
    @Autowired TradingService trading;

    @BeforeEach
    void reset() {
        trading.reset();
    }

    @Test
    void buyGoesThroughKafkaAndIsFilled() {
        Order pending = controller.placeOrder(new OrderRequest("aapl", Side.BUY, 5));
        assertThat(pending.status()).isEqualTo(OrderStatus.PENDING);
        assertThat(pending.symbol()).isEqualTo("AAPL");

        Order done = awaitDone(pending.id());
        assertThat(done.status()).isEqualTo(OrderStatus.FILLED);
        assertThat(done.total()).isPositive();
        assertThat(trading.portfolio().positions()).hasSize(1);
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

    private Order awaitDone(long id) {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
        while (Instant.now().isBefore(deadline)) {
            Order o = controller.order(id);
            if (o.status() != OrderStatus.PENDING) return o;
            try { Thread.sleep(50); } catch (InterruptedException e) { throw new RuntimeException(e); }
        }
        throw new AssertionError("Order " + id + " still pending after 30s");
    }
}
