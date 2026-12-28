package com.secureclipboard.config;

import com.secureclipboard.service.ErrorNotificationService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.time.Clock;

@Configuration
public class ErrorNotificationConfig {
    @Bean
    Clock errorNotificationClock() { return Clock.systemUTC(); }

    /** Also catches exceptions thrown by every @Scheduled method. */
    @Bean(name = "taskScheduler")
    ThreadPoolTaskScheduler taskScheduler(ErrorNotificationService errorNotifications) {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2);
        scheduler.setThreadNamePrefix("scheduled-");
        scheduler.setErrorHandler(error -> errorNotifications.report(error, "scheduled-task", java.util.Map.of()));
        return scheduler;
    }
}
