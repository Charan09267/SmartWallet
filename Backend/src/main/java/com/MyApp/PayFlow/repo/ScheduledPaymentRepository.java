package com.MyApp.PayFlow.repo;

import com.MyApp.PayFlow.entity.ScheduledPaymentEntity;
import com.MyApp.PayFlow.entity.ScheduledPaymentExecutionEntity;
import com.MyApp.PayFlow.entity.UserEntity;
import com.MyApp.PayFlow.entity.enums.ExecutionStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ScheduledPaymentRepository extends JpaRepository<ScheduledPaymentEntity , UUID> {

    @Query("""
            SELECT s FROM ScheduledPaymentEntity s
            WHERE s.status = 'ACTIVE'
            AND s.nextExecution <= :now
            """)
    List<ScheduledPaymentEntity> findPaymentsToExecute(Instant now);

    // Fetch scheduled payments for a sender
    Page<ScheduledPaymentEntity> findBySenderOrderByScheduledAtDesc(UserEntity sender, Pageable pageable);

    // Optional: filter by date range
    Page<ScheduledPaymentEntity> findBySenderAndScheduledAtBetweenOrderByScheduledAtDesc(
            UserEntity sender, Instant from, Instant to, Pageable pageable
    );

    @Query(
            value = """
        SELECT *
        FROM scheduled_payments
        WHERE status = 'ACTIVE'
          AND next_execution IS NOT NULL
          AND next_execution <= :now
        ORDER BY next_execution ASC
        LIMIT :batchSize
        FOR UPDATE SKIP LOCKED
        """,
            nativeQuery = true
    )
    List<ScheduledPaymentEntity> findDueSchedules(
            @Param("now") Instant now,
            @Param("batchSize") int batchSize
    );

    @Query("""
    SELECT e.scheduledPayment.id
    FROM ScheduledPaymentExecutionEntity e
    WHERE e.id = :executionId
""")
    Optional<UUID> findScheduledPaymentIdByExecutionId(UUID executionId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
    SELECT e
    FROM ScheduledPaymentExecutionEntity e
    WHERE e.scheduledPayment.id = :paymentId
      AND e.status IN :statuses
""")
    List<ScheduledPaymentExecutionEntity> findByPaymentIdAndStatusesForUpdate(
            UUID paymentId,
            Collection<ExecutionStatus> statuses
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
    SELECT p
    FROM ScheduledPaymentEntity p
    WHERE p.id = :paymentId
""")
    Optional<ScheduledPaymentEntity> findByIdForUpdate(UUID paymentId);


}
