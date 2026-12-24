package com.MyApp.PayFlow.config;

import com.MyApp.PayFlow.events.ExecutionClaim;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

@Configuration
public class ScheduledPaymentQueueConfig {

    @Bean
    public BlockingQueue<ExecutionClaim> scheduledPaymentQueue(
            @Value("${wallet.scheduled-payment.queue-capacity:100}")
            int capacity
    ) {
        return new LinkedBlockingQueue<>(capacity);
    }
}
