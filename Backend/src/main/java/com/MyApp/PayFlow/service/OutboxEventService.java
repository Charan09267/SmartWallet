package com.MyApp.PayFlow.service;

import com.MyApp.PayFlow.entity.OutboxEventEntity;
import com.MyApp.PayFlow.entity.TransactionEntity;
import com.MyApp.PayFlow.entity.enums.OutboxStatus;
import com.MyApp.PayFlow.entity.enums.TransactionStatus;
import com.MyApp.PayFlow.repo.OutboxEventRepository;
import com.MyApp.PayFlow.repo.TransactionRepo;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class OutboxEventService {

    private static final int MAX_RETRIES = 3;

    private final OutboxEventRepository outboxRepository;
    private final TransactionRepo transactionRepo;

    @Transactional
    public Optional<UUID> claimNextEvent() {

        Instant now = Instant.now();

        // First, look for a new pending event.
        Optional<OutboxEventEntity> event =
                outboxRepository
                        .findFirstByStatusAndNextAttemptAtLessThanEqualOrderByCreatedAtAsc(
                                OutboxStatus.PENDING,
                                now
                        );

        // If none exists, look for an event whose lease expired.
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

        outboxEvent.setStatus(OutboxStatus.PROCESSING);

        // Allow two minutes for processing before another worker can recover it.
        outboxEvent.setLockedUntil(now.plusSeconds(120));

        outboxRepository.save(outboxEvent);

        log.info("Outbox event claimed. eventId={}", outboxEvent.getId());

        return Optional.of(outboxEvent.getId());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(UUID eventId, Exception exception) {

        OutboxEventEntity event = outboxRepository
                .findByIdForUpdate(eventId)
                .orElseThrow(() ->
                        new EntityNotFoundException("Outbox event not found"));

        // Do not overwrite a successful result.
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

            event.setStatus(OutboxStatus.FAILED);

            TransactionEntity transaction = event.getTransaction();
            transaction.setStatus(TransactionStatus.FAILED);

            transactionRepo.save(transaction);

            log.error(
                    "Outbox event permanently failed. eventId={}, retries={}",
                    eventId,
                    retries
            );

        } else {

            event.setStatus(OutboxStatus.PENDING);

            // Exponential backoff: 10 seconds, then 20 seconds.
            long delaySeconds = 10L * (1L << (retries - 1));

            event.setNextAttemptAt(
                    Instant.now().plusSeconds(delaySeconds)
            );

            log.warn(
                    "Outbox event scheduled for retry. eventId={}, retry={}",
                    eventId,
                    retries
            );
        }

        outboxRepository.save(event);
    }
}
