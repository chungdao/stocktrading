package com.example.stocktrading.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface OrderRepository extends JpaRepository<OrderEntity, Long> {

    List<OrderEntity> findTop200ByAccountIdOrderByIdDesc(String accountId);

    @Modifying
    @Query("delete from OrderEntity o where o.accountId = :accountId")
    void deleteByAccountId(@Param("accountId") String accountId);
}
