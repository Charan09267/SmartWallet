package com.MyApp.PayFlow.AsyncProcesses;

import com.MyApp.PayFlow.entity.OutboxEventEntity;
import com.MyApp.PayFlow.entity.TransactionEntity;
import com.MyApp.PayFlow.entity.WalletEntity;
import com.MyApp.PayFlow.entity.enums.OutboxStatus;
import com.MyApp.PayFlow.entity.enums.TransactionStatus;
import com.MyApp.PayFlow.events.OutboxClaim;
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
    private final WalletRepo walletRepo;

    @Transactional
    public void processPayment(OutboxClaim claim) {

        OutboxEventEntity event = outboxRepository
                .findByIdForUpdate(claim.eventId())
                .orElseThrow();

        // Reject stale workers.
        if (event.getStatus() != OutboxStatus.PROCESSING
                || !claim.claimToken().equals(event.getClaimToken())) {
            return;
        }

        TransactionEntity tx = event.getTransaction();

        // Prevent duplicate wallet credit.
        if (tx.getStatus() == TransactionStatus.COMPLETED) {
            event.setStatus(OutboxStatus.PROCESSED);
            event.setProcessedAt(Instant.now());
            event.setLockedUntil(null);
            event.setClaimToken(null);
            return;
        }

        WalletEntity wallet = walletRepo
                .findByIdForUpdate(tx.getWallet().getId())
                .orElseThrow(() ->
                        new EntityNotFoundException("Wallet not found")
                );

        wallet.setBalance(
                wallet.getBalance().add(tx.getAmount())
        );

        tx.setStatus(TransactionStatus.COMPLETED);

        event.setStatus(OutboxStatus.PROCESSED);
        event.setProcessedAt(Instant.now());
        event.setLockedUntil(null);
        event.setClaimToken(null);
    }
}
