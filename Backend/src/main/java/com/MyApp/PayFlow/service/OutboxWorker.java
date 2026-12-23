package com.MyApp.PayFlow.service;

import com.MyApp.PayFlow.AsyncProcesses.PaymentProcessor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
@Slf4j
public class OutboxWorker {

    private static final int BATCH_SIZE = 50;

    private final OutboxEventService outboxEventService;
    private final PaymentProcessor paymentProcessor;

    @Scheduled(fixedDelay = 5000)
    public void processOutboxEvents() {

        log.info("Outbox worker started.");

        for (int i = 0; i < BATCH_SIZE; i++) {

            Optional<UUID> claimedEvent =
                    outboxEventService.claimNextEvent();

            if (claimedEvent.isEmpty()) {
                break;
            }

            UUID eventId = claimedEvent.get();

            try {
                paymentProcessor.processPayment(eventId);

            } catch (Exception exception) {

                log.error(
                        "Payment processing failed. eventId={}",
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
                            "Could not record outbox failure. eventId={}",
                            eventId,
                            failureException
                    );
                }
            }
        }

        log.info("Outbox worker finished.");
    }
}
