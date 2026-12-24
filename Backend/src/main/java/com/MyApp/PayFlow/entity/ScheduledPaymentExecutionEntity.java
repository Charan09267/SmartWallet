package com.MyApp.PayFlow.entity;


import ch.qos.logback.classic.spi.Configurator;
import com.MyApp.PayFlow.entity.enums.ExecutionStatus;
import jakarta.persistence.*;
import lombok.Builder;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "scheduled_payment_executions",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_scheduled_payment_occurrence",
                        columnNames = {"scheduled_payment_id", "scheduled_for"}
                )
        },
        indexes = {
                @Index(
                        name = "idx_execution_status_locked_until",
                        columnList = "status, locked_until"
                ),
                @Index(
                        name = "idx_execution_status_scheduled_for",
                        columnList = "status, scheduled_for"
                )
        }
)
@Getter
@Setter
@Builder
public class ScheduledPaymentExecutionEntity extends BaseEntity {

    @Id
    @GeneratedValue
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "scheduled_payment_id", nullable = false)
    private ScheduledPaymentEntity scheduledPayment;

    @Column(name = "scheduled_for", nullable = false)
    private Instant scheduledFor;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ExecutionStatus status = ExecutionStatus.PENDING;

    @Column(nullable = false)
    private int retryCount = 0;

    @Column(name = "claim_token")
    private UUID claimToken;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "last_error", length = 1000)
    private String lastError;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Version
    private int version;
}
