package com.example.stocktrading.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface HoldingRepository extends JpaRepository<HoldingEntity, Long> {

    Optional<HoldingEntity> findByAccountIdAndSymbol(String accountId, String symbol);

    List<HoldingEntity> findByAccountIdOrderBySymbol(String accountId);

    @Modifying
    @Query("delete from HoldingEntity h where h.accountId = :accountId")
    void deleteByAccountId(@Param("accountId") String accountId);
}
