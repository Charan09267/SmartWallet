package com.MyApp.PayFlow.service;

import com.MyApp.PayFlow.entity.TransactionEntity;
import com.MyApp.PayFlow.entity.TransactionStatusHistoryEntity;
import com.MyApp.PayFlow.entity.enums.TransactionSource;
import com.MyApp.PayFlow.entity.enums.TransactionStatus;
import com.MyApp.PayFlow.entity.enums.TransactionStatusEventType;
import com.MyApp.PayFlow.repo.TransactionStatusHistoryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class TransactionStatusHistoryService {

    private final TransactionStatusHistoryRepository historyRepository;

    @Transactional
    public void recordStatusChange(
            TransactionEntity transaction,
            TransactionSource source,
            TransactionStatus previousStatus,
            TransactionStatus newStatus,
            TransactionStatusEventType eventType,
            String description
    ) {

        TransactionStatusHistoryEntity history =
                TransactionStatusHistoryEntity.builder()
                        .transaction(transaction)
                        .transactionSource(source)
                        .previousStatus(previousStatus)
                        .newStatus(newStatus)
                        .eventType(eventType)
                        .description(description)
                        .build();

        historyRepository.save(history);
    }

}
