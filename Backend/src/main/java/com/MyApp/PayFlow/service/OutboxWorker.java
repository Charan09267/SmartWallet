package com.MyApp.PayFlow.service;

import com.MyApp.PayFlow.AsyncProcesses.OutboxEventTask;
import com.MyApp.PayFlow.AsyncProcesses.PaymentProcessor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

@Component
@RequiredArgsConstructor
@Slf4j
public class OutboxWorker {

    private static final int BATCH_SIZE = 6;

    private final OutboxEventService outboxEventService;
    private final OutboxEventTask outboxEventTask;

    @Scheduled(fixedDelay = 5000)
    public void processOutboxEvents() {

        List<CompletableFuture<Void>> tasks =
                new ArrayList<>();

        for (int i = 0; i < BATCH_SIZE; i++) {

            Optional<UUID> claimed =
                    outboxEventService.claimNextEvent();

            if (claimed.isEmpty()) {
                break;
            }

            tasks.add(
                    outboxEventTask.process(claimed.get())
            );
        }

        // Wait until the current batch finishes.
        CompletableFuture.allOf(
                tasks.toArray(new CompletableFuture[0])
        ).join();
    }
}
