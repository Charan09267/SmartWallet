package com.MyApp.PayFlow.service;

import com.MyApp.PayFlow.entity.OutboxEventEntity;
import com.MyApp.PayFlow.entity.TransactionEntity;
import com.MyApp.PayFlow.entity.enums.OutboxStatus;
import com.MyApp.PayFlow.entity.enums.TransactionStatus;
import com.MyApp.PayFlow.events.OutboxClaim;
import com.MyApp.PayFlow.repo.OutboxEventRepository;
import com.MyApp.PayFlow.repo.TransactionRepo;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OutboxEventService {

    private static final int MAX_RETRIES = 3;

    private final OutboxEventRepository outboxRepository;
    private final TransactionRepo transactionRepo;

    @PersistenceContext
    private EntityManager entityManager;

    @Transactional
    public Optional<OutboxClaim> claimNextEvent() {

        Instant now = Instant.now();

        String sql = """
        SELECT *
        FROM outbox_events
        WHERE
            (status = 'PENDING' AND next_attempt_at <= :now)
            OR
            (status = 'PROCESSING' AND locked_until <= :now)
        ORDER BY create_at ASC
        LIMIT 1
        FOR UPDATE SKIP LOCKED
        """;

        @SuppressWarnings("unchecked")
        List<OutboxEventEntity> events = entityManager
                .createNativeQuery(sql, OutboxEventEntity.class)
                .setParameter("now", now)
                .getResultList();

        if (events.isEmpty()) {
            return Optional.empty();
        }

        OutboxEventEntity event = events.get(0);

        UUID claimToken = UUID.randomUUID();

        event.setStatus(OutboxStatus.PROCESSING);
        event.setClaimToken(claimToken);
        event.setLockedUntil(now.plusSeconds(120));

        return Optional.of(
                new OutboxClaim(event.getId(), claimToken)
        );
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(OutboxClaim claim, Exception exception) {

        OutboxEventEntity event = outboxRepository
                .findByIdForUpdate(claim.eventId())
                .orElseThrow();

        // Ignore failures reported by a worker that no longer owns the event.
        if (event.getStatus() != OutboxStatus.PROCESSING
                || !claim.claimToken().equals(event.getClaimToken())) {
            return;
        }

        int retries = event.getRetryCount() + 1;
        event.setRetryCount(retries);

        String error = exception.getMessage();

        if (error == null || error.isBlank()) {
            error = exception.getClass().getSimpleName();
        }

        event.setLastError(
                error.substring(0, Math.min(error.length(), 1000))
        );

        event.setLockedUntil(null);
        event.setClaimToken(null);

        if (retries >= 3) {

            event.setStatus(OutboxStatus.FAILED);

            TransactionEntity tx = event.getTransaction();
            tx.setStatus(TransactionStatus.FAILED);

        } else {

            event.setStatus(OutboxStatus.PENDING);

            long delaySeconds = 10L * (1L << (retries - 1));

            event.setNextAttemptAt(
                    Instant.now().plusSeconds(delaySeconds)
            );
        }
    }
}
