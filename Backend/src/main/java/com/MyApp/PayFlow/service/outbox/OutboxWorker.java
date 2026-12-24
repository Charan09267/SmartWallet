package com.MyApp.PayFlow.service.outbox;
import com.MyApp.PayFlow.AsyncProcesses.PaymentProcessor;
import com.MyApp.PayFlow.events.OutboxClaim;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import java.util.Optional;

@Component
@RequiredArgsConstructor
@Slf4j
public class OutboxWorker {

    private final OutboxEventService outboxEventService;
    private final PaymentProcessor paymentProcessor;

    private volatile boolean running = true;

    @Async("outboxWorkerExecutor")
    public void runWorker(int workerNumber) {

        log.info("Worker {} started", workerNumber);

        while (running && !Thread.currentThread().isInterrupted()) {

            try {
                Optional<OutboxClaim> claim =
                        outboxEventService.claimNextEvent();

                if (claim.isEmpty()) {
                    Thread.sleep(500);
                    continue;
                }

                OutboxClaim event = claim.get();

                try {
                    paymentProcessor.processPayment(event);

                } catch (Exception exception) {

                    log.error(
                            "Failed to process event: {}",
                            event.eventId(),
                            exception
                    );

                    outboxEventService.recordFailure(
                            event,
                            exception
                    );
                }

            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                break;

            } catch (Exception exception) {
                log.error("Worker {} encountered an error",
                        workerNumber, exception);

                try {
                    Thread.sleep(1000);
                } catch (InterruptedException interruptedException) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
    }
}