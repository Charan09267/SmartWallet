package com.MyApp.PayFlow.repo;

import com.MyApp.PayFlow.entity.ScheduledPaymentExecutionEntity;
import com.MyApp.PayFlow.entity.enums.ExecutionStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ScheduledPaymentExecutionRepository
        extends JpaRepository<ScheduledPaymentExecutionEntity, UUID> {

    @Query(
            value = """
            SELECT *
            FROM scheduled_payment_executions
            WHERE
                (
                    status = 'PENDING'
                    AND next_attempt_at <= :now
                )
                OR
                (
                    status = 'PROCESSING'
                    AND locked_until <= :now
                )
            ORDER BY next_attempt_at ASC
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """,
            nativeQuery = true
    )
    List<ScheduledPaymentExecutionEntity> findExecutionsToClaim(
            @Param("now") Instant now,
            @Param("batchSize") int batchSize
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
    SELECT e
    FROM ScheduledPaymentExecutionEntity e
    WHERE e.id = :executionId
    """)
    Optional<ScheduledPaymentExecutionEntity> findByIdForUpdate(
            @Param("executionId") UUID executionId
    );

    @Query("""
    SELECT e.scheduledPayment.id
    FROM ScheduledPaymentExecutionEntity e
    WHERE e.id = :executionId
""")
    Optional<UUID> findScheduledPaymentIdByExecutionId(
            @Param("executionId") UUID executionId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
    SELECT e
    FROM ScheduledPaymentExecutionEntity e
    WHERE e.scheduledPayment.id = :paymentId
      AND e.status IN :statuses
""")
    List<ScheduledPaymentExecutionEntity> findByPaymentIdAndStatusesForUpdate(
            @Param("paymentId") UUID paymentId,
            @Param("statuses") Collection<ExecutionStatus> statuses
    );
}