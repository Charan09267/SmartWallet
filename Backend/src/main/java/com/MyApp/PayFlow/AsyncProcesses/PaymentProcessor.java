package com.MyApp.PayFlow.AsyncProcesses;

import com.MyApp.PayFlow.entity.OutboxEventEntity;
import com.MyApp.PayFlow.entity.TransactionEntity;
import com.MyApp.PayFlow.entity.WalletEntity;
import com.MyApp.PayFlow.entity.enums.OutboxStatus;
import com.MyApp.PayFlow.entity.enums.TransactionStatus;
import com.MyApp.PayFlow.events.PaymentEvent;
import com.MyApp.PayFlow.repo.OutboxEventRepository;
import com.MyApp.PayFlow.repo.TransactionRepo;
import com.MyApp.PayFlow.repo.WalletRepo;
import jakarta.persistence.EntityNotFoundException;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentProcessor {

    private final OutboxEventRepository outboxRepository;
    private final TransactionRepo transactionRepo;
    private final WalletRepo walletRepo;

    @Transactional
    public void processPayment(UUID eventId) {

        OutboxEventEntity event = outboxRepository
                .findByIdForUpdate(eventId)
                .orElseThrow(() ->
                        new EntityNotFoundException("Outbox event not found"));

        // Prevent duplicate processing.
        if (event.getStatus() == OutboxStatus.PROCESSED) {
            log.info("Event already processed. eventId={}", eventId);
            return;
        }

        if (event.getStatus() != OutboxStatus.PROCESSING) {
            return;
        }

        TransactionEntity transaction = event.getTransaction();

        // Defensive check for an already-completed transaction.
        if (transaction.getStatus() == TransactionStatus.COMPLETED) {
            event.setStatus(OutboxStatus.PROCESSED);
            event.setProcessedAt(Instant.now());
            event.setLockedUntil(null);
            outboxRepository.save(event);
            return;
        }

        if (transaction.getStatus() != TransactionStatus.PROCESSING) {
            throw new IllegalStateException(
                    "Transaction is not eligible for processing: "
                            + transaction.getId()
            );
        }

        // Only process top-up events through this processor.
        if (!"WALLET_TOPUP".equals(event.getEventType())
                || !"ADD_MONEY".equals(transaction.getReferenceType())) {
            throw new IllegalStateException(
                    "Invalid top-up event: " + eventId
            );
        }

        // Lock the wallet before modifying its balance.
        WalletEntity wallet = walletRepo
                .findByUserIdForUpdate(transaction.getUser().getId())
                .orElseThrow(() ->
                        new EntityNotFoundException("Wallet not found"));

        wallet.setBalance(
                wallet.getBalance().add(transaction.getAmount())
        );

        walletRepo.save(wallet);

        // Complete the financial transaction.
        transaction.setStatus(TransactionStatus.COMPLETED);
        transactionRepo.save(transaction);

        // Complete the outbox event.
        event.setStatus(OutboxStatus.PROCESSED);
        event.setProcessedAt(Instant.now());
        event.setLockedUntil(null);
        event.setLastError(null);

        outboxRepository.save(event);

        log.info(
                "Top-up completed successfully. transactionId={}, eventId={}",
                transaction.getId(),
                eventId
        );
    }
}
