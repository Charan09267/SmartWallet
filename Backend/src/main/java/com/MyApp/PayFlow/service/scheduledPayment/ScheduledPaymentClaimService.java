package com.MyApp.PayFlow.service.scheduledPayment;

import com.MyApp.PayFlow.entity.ScheduledPaymentExecutionEntity;
import com.MyApp.PayFlow.entity.enums.ExecutionStatus;
import com.MyApp.PayFlow.events.ExecutionClaim;
import com.MyApp.PayFlow.repo.ScheduledPaymentExecutionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ScheduledPaymentClaimService {

    private final ScheduledPaymentExecutionRepository executionRepository;

    @Value("${wallet.scheduled-payment.claim-lease-seconds:60}")
    private long claimLeaseSeconds;

    @Transactional
    public List<ExecutionClaim> claimExecutions(int batchSize) {

        if (batchSize <= 0) {
            return List.of();
        }

        Instant now = Instant.now();

        List<ScheduledPaymentExecutionEntity> executions =
                executionRepository.findExecutionsToClaim(now, batchSize);

        List<ExecutionClaim> claims = new ArrayList<>();

        for (ScheduledPaymentExecutionEntity execution : executions) {

            UUID claimToken = UUID.randomUUID();

            execution.setStatus(ExecutionStatus.PROCESSING);
            execution.setClaimToken(claimToken);
            execution.setLockedUntil(now.plusSeconds(claimLeaseSeconds));

            claims.add(new ExecutionClaim(
                    execution.getId(),
                    claimToken
            ));
        }

        // Dirty checking persists the modified entities at transaction commit.
        return claims;
    }

}
