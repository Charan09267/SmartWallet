package com.MyApp.PayFlow.component;

import com.MyApp.PayFlow.events.ExecutionClaim;
import com.MyApp.PayFlow.service.scheduledPayment.ScheduledPaymentClaimService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.BlockingQueue;

@Component
@RequiredArgsConstructor
@Slf4j
public class ScheduledPaymentScheduler {

    private final ScheduledPaymentClaimService claimService;
    private final BlockingQueue<ExecutionClaim> scheduledPaymentQueue;

    @Scheduled(fixedDelayString =
            "${wallet.scheduled-payment.scheduler-interval:5000}")
    public void discoverAndEnqueue() {

        int availableSlots = scheduledPaymentQueue.remainingCapacity();

        if (availableSlots == 0) {
            return;
        }

        List<ExecutionClaim> claims =
                claimService.claimExecutions(availableSlots);

        for (ExecutionClaim claim : claims) {

            boolean added = scheduledPaymentQueue.offer(claim);

            if (!added) {
                log.error(
                        "Could not enqueue claimed execution {}. " +
                                "It will be recovered after its lease expires.",
                        claim.executionId()
                );
            }
        }

        if (!claims.isEmpty()) {
            log.info("Enqueued {} scheduled payment executions", claims.size());
        }
    }
}
