package com.MyApp.PayFlow.AsyncProcesses;

import com.MyApp.PayFlow.service.OutboxEventService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

@Service
@RequiredArgsConstructor
@Slf4j
public class OutboxEventTask {

    private final PaymentProcessor paymentProcessor;
    private final OutboxEventService outboxEventService;

    @Async("outboxTaskExecutor")
    public CompletableFuture<Void> process(UUID eventId) {

        try {
            paymentProcessor.processPayment(eventId);

        } catch (Exception exception) {

            log.error(
                    "Failed to process outbox event: {}",
                    eventId,
                    exception
            );

            try {
                outboxEventService.recordFailure(
                        eventId,
                        exception
                );
            } catch (Exception failureException) {
                log.error(
                        "Could not record failure for event: {}",
                        eventId,
                        failureException
                );
            }
        }

        return CompletableFuture.completedFuture(null);
    }
}
