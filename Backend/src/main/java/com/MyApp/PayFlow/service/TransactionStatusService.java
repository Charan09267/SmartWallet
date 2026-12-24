package com.MyApp.PayFlow.service;

import com.MyApp.PayFlow.entity.TransactionEntity;
import com.MyApp.PayFlow.entity.enums.TransactionSource;
import com.MyApp.PayFlow.entity.enums.TransactionStatus;
import com.MyApp.PayFlow.entity.enums.TransactionStatusEventType;
import com.MyApp.PayFlow.repo.TransactionRepo;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class TransactionStatusService {

    private final TransactionRepo transactionRepository;
    private final TransactionStatusHistoryService historyService;

    private static final Map<TransactionStatus, Set<TransactionStatus>>
            ALLOWED_TRANSITIONS = Map.of(
            TransactionStatus.INTIATED,
            Set.of(
                    TransactionStatus.PROCESSING,
                    TransactionStatus.COMPLETED,
                    TransactionStatus.FAILED
            ),

            TransactionStatus.PROCESSING,
            Set.of(
                    TransactionStatus.COMPLETED,
                    TransactionStatus.FAILED
            ),

            TransactionStatus.COMPLETED,
            Set.of(),

            TransactionStatus.FAILED,
            Set.of()
    );

    @Transactional
    public void recordCreation(
            TransactionEntity transaction,
            TransactionSource source,
            String description
    ) {
        if (transaction.getId() == null) {
            throw new IllegalArgumentException(
                    "Save the transaction before recording its history"
            );
        }

        if (transaction.getStatus() == null) {
            throw new IllegalArgumentException(
                    "Initial transaction status cannot be null"
            );
        }

        historyService.recordStatusChange(
                transaction,
                source,
                null,
                transaction.getStatus(),
                TransactionStatusEventType.CREATED,
                description
        );
    }

    @Transactional
    public void changeStatus(
            TransactionEntity transaction,
            TransactionStatus newStatus,
            TransactionSource source,
            String description
    ) {
        TransactionStatus previousStatus = transaction.getStatus();

        if (previousStatus == null || newStatus == null) {
            throw new IllegalArgumentException(
                    "Transaction statuses cannot be null"
            );
        }

        Set<TransactionStatus> allowed =
                ALLOWED_TRANSITIONS.getOrDefault(
                        previousStatus,
                        Set.of()
                );

        if (!allowed.contains(newStatus)) {
            throw new IllegalStateException(
                    "Invalid transaction status transition: "
                            + previousStatus + " -> " + newStatus
            );
        }

        transaction.setStatus(newStatus);
        transactionRepository.save(transaction);

        historyService.recordStatusChange(
                transaction,
                source,
                previousStatus,
                newStatus,
                getEventType(newStatus),
                description
        );
    }

    private TransactionStatusEventType getEventType(
            TransactionStatus status
    ) {
        return switch (status) {
            case PROCESSING -> TransactionStatusEventType.PROCESSING;
            case COMPLETED -> TransactionStatusEventType.COMPLETED;
            case FAILED -> TransactionStatusEventType.FAILED;
            default -> throw new IllegalArgumentException(
                    "Unsupported status event: " + status
            );
        };
    }
}