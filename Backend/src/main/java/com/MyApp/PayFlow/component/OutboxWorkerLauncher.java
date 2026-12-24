package com.MyApp.PayFlow.component;

import com.MyApp.PayFlow.service.outbox.OutboxWorker;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class OutboxWorkerLauncher {

    private final OutboxWorker outboxWorker;

    @EventListener(ApplicationReadyEvent.class)
    public void startWorkers() {

        for (int i = 1; i <= 6; i++) {
            outboxWorker.runWorker(i);
        }
    }
}
