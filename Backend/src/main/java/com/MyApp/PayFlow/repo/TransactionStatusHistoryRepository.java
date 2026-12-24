package com.MyApp.PayFlow.repo;

import com.MyApp.PayFlow.entity.TransactionEntity;
import com.MyApp.PayFlow.entity.TransactionStatusHistoryEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface TransactionStatusHistoryRepository
        extends JpaRepository<TransactionStatusHistoryEntity, UUID> {

    Page<TransactionStatusHistoryEntity>
    findByTransactionOrderByCreatedAtDesc(
            TransactionEntity transaction,
            Pageable pageable
    );
}