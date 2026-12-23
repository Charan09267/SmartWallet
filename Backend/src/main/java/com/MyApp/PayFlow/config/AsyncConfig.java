package com.MyApp.PayFlow.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
@EnableAsync
public class AsyncConfig {

    @Bean(name = "outboxWorkerExecutor")
    public ThreadPoolTaskExecutor outboxWorkerExecutor() {

        ThreadPoolTaskExecutor executor =
                new ThreadPoolTaskExecutor();

        executor.setCorePoolSize(6);
        executor.setMaxPoolSize(6);

        // No large queue of already-claimed events.
        executor.setQueueCapacity(0);

        executor.setThreadNamePrefix("outbox-worker-");

        executor.setWaitForTasksToCompleteOnShutdown(false);

        executor.initialize();

        return executor;
    }
}
