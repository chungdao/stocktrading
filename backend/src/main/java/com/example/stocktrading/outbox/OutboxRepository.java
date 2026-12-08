package com.example.stocktrading.outbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface OutboxRepository extends JpaRepository<OutboxEvent, Long> {

    /**
     * Transaction-scoped PostgreSQL advisory lock. Only one relay (across all backend instances)
     * publishes at a time, which keeps messages in outbox order. Released at commit/rollback.
     */
    @Query(value = "select pg_try_advisory_xact_lock(:key)", nativeQuery = true)
    boolean tryRelayLock(@Param("key") long key);

    @Query(value = "select * from outbox where published_at is null order by id limit :limit", nativeQuery = true)
    List<OutboxEvent> findUnpublished(@Param("limit") int limit);

    List<OutboxEvent> findByAggregateTypeAndAggregateId(String aggregateType, String aggregateId);

    @Modifying
    @Query("delete from OutboxEvent o where o.publishedAt < :before")
    int deletePublishedBefore(@Param("before") Instant before);
}
