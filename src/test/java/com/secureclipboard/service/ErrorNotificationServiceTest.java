package com.secureclipboard.service;

import com.secureclipboard.config.AppProperties;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class ErrorNotificationServiceTest {
    @Test
    void skipsWhenDisabledOrNoDestinationOrNoSender() {
        MutableClock clock = new MutableClock();
        RecordingSender sender = new RecordingSender(true);
        AppProperties disabled = properties();
        disabled.getTelegram().setEnabled(false);
        new ErrorNotificationService(disabled, List.of(sender), clock).report(error(), "http", Map.of());

        AppProperties noChat = properties();
        noChat.getTelegram().setAlertChatId(null);
        new ErrorNotificationService(noChat, List.of(sender), clock).report(error(), "http", Map.of());
        new ErrorNotificationService(properties(), List.of(), clock).report(error(), "http", Map.of());

        assertThat(sender.messages).isEmpty();
    }

    @Test
    void sanitizesSecretsAndAllowsOnlyKnownContext() {
        RecordingSender sender = new RecordingSender(true);
        ErrorNotificationService service = new ErrorNotificationService(
                properties(), List.of(sender), new MutableClock());

        RuntimeException error = new RuntimeException(
                "<unsafe> password=my secret phrase; {\"token\":\"json-secret\"} "
                        + "/x?apiKey=url-secret Bearer bearer-secret alice@example.com");

        service.report(error, "http", Map.of(
                "method", "POST",
                "task", "test-task",
                "path", "/api/test?token=ignored",
                "clipboardId", "private-clipboard-id",
                "messageType", "sensitive-message-type",
                "password", "context-secret",
                "unknown", "drop-me"
        ));

        String message = sender.messages.getFirst();

        assertThat(message).contains("POST", "test-task", "&lt;unsafe&gt;");
        assertThat(message).doesNotContain(
                "my secret phrase",
                "json-secret",
                "url-secret",
                "bearer-secret",
                "alice@example.com",
                "context-secret",
                "drop-me",
                "/api/test",
                "ignored",
                "private-clipboard-id",
                "sensitive-message-type"
        );
    }

    @Test
    void retriesFailedDeliveryAfterRetryWindowAndThenThrottlesSuccessfulDelivery() {
        MutableClock clock = new MutableClock();
        RecordingSender sender = new RecordingSender(false, true, true);
        ErrorNotificationService service = new ErrorNotificationService(properties(), List.of(sender), clock);

        service.report(error(), "scheduled-task", Map.of());
        clock.advance(Duration.ofSeconds(59));
        service.report(error(), "scheduled-task", Map.of());
        clock.advance(Duration.ofSeconds(1));
        service.report(error(), "scheduled-task", Map.of());
        clock.advance(Duration.ofSeconds(599));
        service.report(error(), "scheduled-task", Map.of());
        clock.advance(Duration.ofSeconds(1));
        service.report(error(), "scheduled-task", Map.of());

        assertThat(sender.attempts).isEqualTo(3);
        assertThat(sender.messages).hasSize(3);
    }

    @Test
    void sendsDifferentFingerprintsIndependentlyAndCleansUpExpiredState() {
        MutableClock clock = new MutableClock();
        RecordingSender sender = new RecordingSender(true);
        AppProperties properties = properties();
        properties.getTelegram().setErrorStateTtlSeconds(10);
        ErrorNotificationService service = new ErrorNotificationService(properties, List.of(sender), clock);

        service.report(new IllegalStateException("first"), "http", Map.of());
        service.report(new IllegalArgumentException("second"), "http", Map.of());
        assertThat(sender.messages).hasSize(2);
        assertThat(service.trackedErrorCount()).isEqualTo(2);

        clock.advance(Duration.ofSeconds(11));
        service.cleanupExpiredStates();
        assertThat(service.trackedErrorCount()).isZero();
    }

    @Test
    void keepsHtmlBalancedAndWithinTelegramLimitForLargeTrace() {
        RecordingSender sender = new RecordingSender(true);
        ErrorNotificationService service = new ErrorNotificationService(properties(), List.of(sender), new MutableClock());
        RuntimeException error = new RuntimeException("<".repeat(10_000));

        service.report(error, "http", Map.of("path", "/".repeat(10_000)));

        String message = sender.messages.getFirst();
        assertThat(message).hasSizeLessThanOrEqualTo(4_000);
        assertThat(message).endsWith("</pre>");
        assertThat(message).contains("&lt;");
    }

    @Test
    void senderFailureNeverEscapes() {
        ErrorNotificationService service = new ErrorNotificationService(properties(),
                List.of((chatId, text) -> { throw new IllegalStateException("Telegram unavailable"); }), new MutableClock());
        assertThatCode(() -> service.report(error(), "scheduled-task", Map.of())).doesNotThrowAnyException();
    }


    @Test
    void releasesReservationWhenDistributedThrottleThrowsAndRetriesSuccessfully() {
        MutableClock clock = new MutableClock();
        RecordingSender sender = new RecordingSender(true);
        int[] throttleAttempts = {0};

        ErrorNotificationThrottle throttle = new ErrorNotificationThrottle() {
            @Override
            public boolean tryAcquire(String fingerprint, Duration retryWindow) {
                throttleAttempts[0]++;
                if (throttleAttempts[0] == 1) {
                    throw new IllegalStateException("Redis unavailable");
                }
                return true;
            }

            @Override
            public void markDelivered(String fingerprint, Duration throttleWindow) {
                // No additional coordination is needed in this test.
            }
        };

        ErrorNotificationService service = new ErrorNotificationService(
                properties(),
                List.of(sender),
                List.of(throttle),
                clock
        );

        // First attempt fails after the local reservation has been acquired.
        service.report(error(), "scheduled-task", Map.of());

        assertThat(sender.attempts).isZero();

        // Retry after the configured retry window.
        clock.advance(Duration.ofSeconds(60));
        service.report(error(), "scheduled-task", Map.of());

        assertThat(throttleAttempts[0]).isEqualTo(2);
        assertThat(sender.attempts).isEqualTo(1);
        assertThat(sender.messages).hasSize(1);
    }


    @Test
    void concurrentIdenticalErrorsResultInOneDeliveryAttempt() throws Exception {
        RecordingSender sender = new RecordingSender(true);
        ErrorNotificationService service = new ErrorNotificationService(properties(), List.of(sender), new MutableClock());
        try (ExecutorService executor = Executors.newFixedThreadPool(8)) {
            for (int index = 0; index < 20; index++) {
                executor.submit(() -> service.report(error(), "http", Map.of("path", "/api/test")));
            }
            executor.shutdown();
            assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(sender.attempts).isEqualTo(1);
    }

    private static AppProperties properties() {
        AppProperties properties = new AppProperties();
        properties.getTelegram().setEnabled(true);
        properties.getTelegram().setAlertChatId(123456L);
        properties.getTelegram().setErrorThrottleSeconds(600);
        properties.getTelegram().setErrorRetrySeconds(60);
        return properties;
    }

    private static RuntimeException error() {
        return new RuntimeException("database failed");
    }

    private static final class RecordingSender implements TelegramMessageSender {
        private final List<Boolean> outcomes;
        private final List<String> messages = new ArrayList<>();
        private int attempts;

        private RecordingSender(Boolean... outcomes) { this.outcomes = List.of(outcomes); }

        @Override
        public synchronized boolean sendMessage(long chatId, String text) {
            messages.add(text);
            boolean result = outcomes.get(Math.min(attempts, outcomes.size() - 1));
            attempts++;
            return result;
        }
    }

    private static final class MutableClock extends Clock {
        private Instant instant = Instant.parse("2026-12-24T10:15:30Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return instant; }
        private void advance(Duration duration) { instant = instant.plus(duration); }
    }
}
