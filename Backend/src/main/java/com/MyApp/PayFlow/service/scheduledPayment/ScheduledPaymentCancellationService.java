package com.MyApp.PayFlow.service.scheduledPayment;

import com.MyApp.PayFlow.entity.ScheduledPaymentEntity;
import com.MyApp.PayFlow.entity.ScheduledPaymentExecutionEntity;
import com.MyApp.PayFlow.entity.enums.ExecutionStatus;
import com.MyApp.PayFlow.entity.enums.ScheduledPaymentStatus;
import com.MyApp.PayFlow.events.ExecutionClaim;
import com.MyApp.PayFlow.repo.ScheduledPaymentExecutionRepository;
import com.MyApp.PayFlow.repo.ScheduledPaymentRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class ScheduledPaymentCancellationService {

    private final ScheduledPaymentRepository paymentRepository;
    private final ScheduledPaymentExecutionRepository executionRepository;


    @Transactional
    public void cancelPayment(UUID paymentId, UUID userId) {

        // 1. Lock parent schedule first.
        ScheduledPaymentEntity payment = paymentRepository
                .findByIdForUpdate(paymentId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Scheduled payment not found"
                ));

        // 2. Verify sender ownership.
        if (!payment.getSender().getId().equals(userId)) {
            throw new AccessDeniedException(
                    "You cannot cancel this scheduled payment"
            );
        }

        // 3. Handle repeated cancellation.
        if (payment.getStatus() == ScheduledPaymentStatus.CANCELLED) {
            return;
        }

        if (payment.getStatus() != ScheduledPaymentStatus.ACTIVE) {
            throw new IllegalStateException(
                    "Only active scheduled payments can be cancelled"
            );
        }

        // 4. Cancel the parent schedule.
        payment.setStatus(ScheduledPaymentStatus.CANCELLED);
        payment.setNextExecution(null);

        // 5. Lock all pending and processing executions.
        List<ScheduledPaymentExecutionEntity> executions =
                executionRepository.findByPaymentIdAndStatusesForUpdate(
                        paymentId,
                        List.of(
                                ExecutionStatus.PENDING,
                                ExecutionStatus.PROCESSING
                        )
                );

        // 6. Cancel each execution.
        Instant cancelledAt = Instant.now();

        for (ScheduledPaymentExecutionEntity execution : executions) {

            execution.setStatus(ExecutionStatus.CANCELLED);
            execution.setClaimToken(null);
            execution.setLockedUntil(null);
            execution.setCompletedAt(cancelledAt);
            execution.setLastError("Cancelled by sender");
        }

        log.info(
                "Cancelled scheduled payment {} and {} pending executions",
                paymentId,
                executions.size()
        );
    }
}