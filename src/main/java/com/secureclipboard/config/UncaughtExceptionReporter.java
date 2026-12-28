package com.secureclipboard.config;

import com.secureclipboard.service.ErrorNotificationService;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;

/** Last-resort reporting for exceptions that escape a non-Spring thread. */
@Component
public class UncaughtExceptionReporter {
    private static final Logger log = LoggerFactory.getLogger(UncaughtExceptionReporter.class);
    private final ErrorNotificationService errorNotifications;

    public UncaughtExceptionReporter(ErrorNotificationService errorNotifications) {
        this.errorNotifications = errorNotifications;
    }

    @PostConstruct
    void install() {
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            log.error("Uncaught exception on thread {}", thread.getName(), error);
            errorNotifications.report(error, "uncaught-thread", Map.of("thread", thread.getName()));
            if (previous != null) previous.uncaughtException(thread, error);
        });
    }
}
