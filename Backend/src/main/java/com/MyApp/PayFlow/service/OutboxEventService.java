package com.MyApp.PayFlow.service;

import com.MyApp.PayFlow.entity.OutboxEventEntity;
import com.MyApp.PayFlow.entity.TransactionEntity;
import com.MyApp.PayFlow.entity.enums.OutboxStatus;
import com.MyApp.PayFlow.entity.enums.TransactionStatus;
import com.MyApp.PayFlow.repo.OutboxEventRepository;
import com.MyApp.PayFlow.repo.TransactionRepo;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OutboxEventService {

    private static final int MAX_RETRIES = 3;

    private final OutboxEventRepository outboxRepository;
    private final TransactionRepo transactionRepo;

    // Claim the next available event.
    @Transactional
    public Optional<UUID> claimNextEvent() {

        Instant now = Instant.now();

        // First, look for pending events ready for processing.
        Optional<OutboxEventEntity> event =
                outboxRepository
                        .findFirstByStatusAndNextAttemptAtLessThanEqualOrderByCreatedAtAsc(
                                OutboxStatus.PENDING,
                                now
                        );

        // If none are available, look for expired processing leases.
        if (event.isEmpty()) {
            event = outboxRepository
                    .findFirstByStatusAndLockedUntilLessThanEqualOrderByCreatedAtAsc(
                            OutboxStatus.PROCESSING,
                            now
                    );
        }

        if (event.isEmpty()) {
            return Optional.empty();
        }

        OutboxEventEntity outboxEvent = event.get();

        // Claim the event for 120 seconds.
        outboxEvent.setStatus(OutboxStatus.PROCESSING);
        outboxEvent.setLockedUntil(now.plusSeconds(120));

        outboxRepository.save(outboxEvent);

        return Optional.of(outboxEvent.getId());
    }


    // Record a processing failure and schedule a retry.
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(UUID eventId, Exception exception) {

        OutboxEventEntity event = outboxRepository
                .findByIdForUpdate(eventId)
                .orElseThrow(() ->
                        new EntityNotFoundException("Outbox event not found")
                );

        // Do not overwrite a successfully processed event.
        if (event.getStatus() == OutboxStatus.PROCESSED) {
            return;
        }

        int retries = event.getRetryCount() + 1;

        event.setRetryCount(retries);
        event.setLockedUntil(null);

        String error = exception.getMessage();

        if (error == null || error.isBlank()) {
            error = exception.getClass().getSimpleName();
        }

        event.setLastError(
                error.substring(0, Math.min(error.length(), 1000))
        );

        if (retries >= MAX_RETRIES) {

            // No more retries. Mark the event and transaction as failed.
            event.setStatus(OutboxStatus.FAILED);

            TransactionEntity transaction = event.getTransaction();
            transaction.setStatus(TransactionStatus.FAILED);

            transactionRepo.save(transaction);

        } else {

            // Retry after 10 seconds, then 20 seconds.
            event.setStatus(OutboxStatus.PENDING);

            long delaySeconds = 10L * (1L << (retries - 1));

            event.setNextAttemptAt(
                    Instant.now().plusSeconds(delaySeconds)
            );
        }

        outboxRepository.save(event);
    }
}
