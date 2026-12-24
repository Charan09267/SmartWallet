package com.MyApp.PayFlow.component;

import com.MyApp.PayFlow.events.ExecutionClaim;
import com.MyApp.PayFlow.service.scheduledPayment.ScheduledPaymentProcessor;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Component
@RequiredArgsConstructor
@Slf4j
public class ScheduledPaymentWorkerPool implements ApplicationRunner {

    private final BlockingQueue<ExecutionClaim> scheduledPaymentQueue;
    private final ScheduledPaymentProcessor paymentProcessor;

    @Value("${wallet.scheduled-payment.worker-count:6}")
    private int workerCount;

    private ExecutorService executor;

    @Override
    public void run(ApplicationArguments args) {

        executor = Executors.newFixedThreadPool(workerCount);

        for (int i = 0; i < workerCount; i++) {
            executor.submit(this::consume);
        }
    }

    private void consume() {

        while (!Thread.currentThread().isInterrupted()) {

            try {
                ExecutionClaim claim = scheduledPaymentQueue.take();

                try {
                    paymentProcessor.processClaim(claim);

                } catch (Exception ex) {

                    log.error(
                            "Failed to process execution {}",
                            claim.executionId(),
                            ex
                    );

                    try {
                        paymentProcessor.recordFailure(claim, ex);
                    } catch (Exception failureEx) {
                        log.error(
                                "Could not record failure for execution {}",
                                claim.executionId(),
                                failureEx
                        );
                    }
                }

            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        if (executor != null) {
            executor.shutdownNow();
        }
    }
}