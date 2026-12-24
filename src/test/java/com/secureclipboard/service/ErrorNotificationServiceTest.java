package com.secureclipboard.service;

import com.secureclipboard.config.AppProperties;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class ErrorNotificationServiceTest {
    @Test
    void sendsSanitizedReportAndSuppressesRepeatedErrors() {
        AppProperties properties = enabledProperties();
        List<String> messages = new ArrayList<>();
        ErrorNotificationService service = new ErrorNotificationService(properties,
                List.of((chatId, text) -> messages.add(text)), fixedClock());

        RuntimeException error = new RuntimeException("token=super-secret user=alice@example.com");
        service.report(error, "http", Map.of("path", "/api/test", "password", "not-for-telegram"));
        service.report(error, "http", Map.of("path", "/api/test"));

        assertThat(messages).hasSize(1);
        assertThat(messages.getFirst()).contains("RuntimeException", "/api/test", "[REDACTED]");
        assertThat(messages.getFirst()).doesNotContain("super-secret", "alice@example.com", "not-for-telegram");
    }

    @Test
    void neverLetsTelegramFailureEscapeToTheApplication() {
        ErrorNotificationService service = new ErrorNotificationService(enabledProperties(),
                List.of((chatId, text) -> { throw new IllegalStateException("Telegram unavailable"); }), fixedClock());
        assertThatCode(() -> service.report(new RuntimeException("database failed"), "scheduled-task", Map.of()))
                .doesNotThrowAnyException();
    }

    private static AppProperties enabledProperties() {
        AppProperties properties = new AppProperties();
        properties.getTelegram().setEnabled(true);
        properties.getTelegram().setAlertChatId(123456L);
        properties.getTelegram().setErrorThrottleSeconds(600);
        return properties;
    }

    private static Clock fixedClock() {
        return Clock.fixed(Instant.parse("2026-12-24T10:15:30Z"), ZoneOffset.UTC);
    }
}
