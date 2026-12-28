package com.secureclipboard.service;

import com.secureclipboard.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** Sends sanitized, rate-limited operational error reports. Never throws. */
@Service
public class ErrorNotificationService {
    private static final Logger log = LoggerFactory.getLogger(ErrorNotificationService.class);
    private static final int TELEGRAM_MESSAGE_LIMIT = 4_000;
    private static final int MAX_MESSAGE_LENGTH = 160;
    private static final int MAX_CONTEXT_ENTRIES = 2;
    private static final int MAX_CONTEXT_KEY_LENGTH = 40;
    private static final int MAX_CONTEXT_VALUE_LENGTH = 40;
    private static final Set<String> CONTEXT_ALLOWLIST = Set.of(
            "method", "task", "thread");
    private static final Pattern KEY_VALUE_SECRET = Pattern.compile(
            "(?i)(password|passphrase|token|api[_-]?key|authorization|cookie|secret)"
                    + "\\s*([=:])\\s*(?:\"[^\"]*\"|'[^']*'|[^,;\\r\\n]*)");
    private static final Pattern JSON_SECRET = Pattern.compile(
            "(?i)(\"(?:password|passphrase|token|api[_-]?key|authorization|cookie|secret)\"\\s*:\\s*)"
                    + "(?:\"(?:\\\\.|[^\"])*\"|[^,}\\]\\r\\n]+)");
    private static final Pattern URL_SECRET = Pattern.compile(
            "(?i)([?&](?:password|passphrase|token|api[_-]?key|authorization|cookie|secret)=)[^&#\\s]+");
    private static final Pattern BEARER_TOKEN = Pattern.compile("(?i)Bearer\\s+[A-Za-z0-9._~+/-]+=*");
    private static final Pattern EMAIL_ADDRESS = Pattern.compile("(?i)\\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}\\b");

    private final AppProperties properties;
    private final List<TelegramMessageSender> senders;
    private final List<ErrorNotificationThrottle> distributedThrottles;
    private final Clock clock;
    private final Map<String, NotificationState> recentErrors = new ConcurrentHashMap<>();

    public ErrorNotificationService(AppProperties properties, List<TelegramMessageSender> senders, Clock clock) {
        this(properties, senders, List.of(), clock);
    }

    @Autowired
    public ErrorNotificationService(AppProperties properties, List<TelegramMessageSender> senders,
                                    List<ErrorNotificationThrottle> distributedThrottles, Clock clock) {
        this.properties = properties;
        this.senders = senders;
        this.distributedThrottles = distributedThrottles;
        this.clock = clock;
    }


    public void report(Throwable error, String origin, Map<String, ?> context) {
        Reservation reservation = null;
        Instant reservationTime = null;
        boolean reservationReleased = false;

        try {
            if (error == null || !properties.getTelegram().isEnabled()
                    || properties.getTelegram().getAlertChatId() == null
                    || senders.isEmpty()) {
                return;
            }

            Instant now = clock.instant();
            reservationTime = now;

            String fingerprint = error.getClass().getName() + "|"
                    + sanitize(error.getMessage()) + "|" + origin;

            reservation = reserve(fingerprint, now);
            if (!reservation.send()) {
                return;
            }

            if (!tryAcquireDistributed(fingerprint)) {
                return;
            }

            boolean delivered = send(buildMessage(
                    error, origin, context, now, reservation.suppressedCount()));

            complete(reservation.state(), delivered, clock.instant());
            reservationReleased = true;

            if (delivered) {
                markDistributedDelivered(fingerprint);
            }

            if (!delivered) {
                log.error("Telegram error notification was not delivered; retry will be allowed later");
            }
        } catch (Exception reportingFailure) {
            log.error("Failed while preparing Telegram error notification", reportingFailure);
        } finally {
            if (reservation != null && reservation.send() && !reservationReleased) {
                cancelReservation(reservation.state(), reservationTime);
            }
        }
    }


    private boolean send(String message) {
        boolean delivered = false;
        for (TelegramMessageSender sender : senders) {
            try {
                delivered |= sender.sendMessage(properties.getTelegram().getAlertChatId(), message);
            } catch (Exception notificationFailure) {
                log.error("Failed to send Telegram error notification", notificationFailure);
            }
        }
        return delivered;
    }

    private Reservation reserve(String fingerprint, Instant now) {
        NotificationState state = recentErrors.computeIfAbsent(fingerprint, ignored -> new NotificationState());
        synchronized (state) {
            state.lastTouched = now;
            if (state.inFlight || isWithin(state.lastSent, properties.getTelegram().getErrorThrottleSeconds(), now)
                    || isWithin(state.lastAttempt, properties.getTelegram().getErrorRetrySeconds(), now)) {
                state.suppressed++;
                return Reservation.skip();
            }
            state.inFlight = true;
            state.lastAttempt = now;
            return new Reservation(true, state, state.suppressed);
        }
    }

    private void complete(NotificationState state, boolean delivered, Instant now) {
        synchronized (state) {
            state.inFlight = false;
            state.lastTouched = now;
            if (delivered) {
                state.lastSent = now;
                state.suppressed = 0;
            }
        }
    }

    private boolean tryAcquireDistributed(String fingerprint) {
        if (distributedThrottles.isEmpty()) return true;
        return distributedThrottles.getFirst().tryAcquire(fingerprint,
                Duration.ofSeconds(Math.max(1, properties.getTelegram().getErrorRetrySeconds())));
    }

    private void markDistributedDelivered(String fingerprint) {
        if (!distributedThrottles.isEmpty()) {
            distributedThrottles.getFirst().markDelivered(fingerprint,
                    Duration.ofSeconds(Math.max(1, properties.getTelegram().getErrorThrottleSeconds())));
        }
    }

    private void cancelReservation(NotificationState state, Instant now) {
        synchronized (state) {
            state.inFlight = false;
            state.lastTouched = now;
            state.suppressed++;
        }
    }

    private static boolean isWithin(Instant since, int seconds, Instant now) {
        return since != null && now.isBefore(since.plusSeconds(Math.max(1, seconds)));
    }

    private String buildMessage(Throwable error, String origin, Map<String, ?> context,
                                Instant timestamp, long suppressedCount) {
        StringBuilder prefix = new StringBuilder("<b>Clipbird production error</b>\n")
                .append("<b>Time:</b> ").append(escape(timestamp.toString())).append("\n")
                .append("<b>Type:</b> ").append(escape(limit(error.getClass().getName(), 120))).append("\n")
                .append("<b>Message:</b> ").append(escape(limit(sanitize(error.getMessage()), MAX_MESSAGE_LENGTH))).append("\n")
                .append("<b>Origin:</b> ").append(escape(limit(sanitize(origin), 60))).append("\n");
        StackTraceElement source = firstApplicationFrame(error);
        if (source != null) prefix.append("<b>Source:</b> ").append(escape(limit(source.toString(), 160))).append("\n");
        if (suppressedCount > 0) prefix.append("<b>Repeated:</b> ").append(suppressedCount).append(" identical error(s) were suppressed\n");
        appendContext(prefix, context);

        String traceOpen = "<b>Stack trace:</b>\n<pre>";
        String traceClose = "</pre>";
        int traceLimit = Math.max(0, TELEGRAM_MESSAGE_LIMIT - prefix.length() - traceOpen.length() - traceClose.length());
        return prefix.append(traceOpen).append(escapeLimited(sanitize(stackTrace(error)), traceLimit)).append(traceClose).toString();
    }

    private void appendContext(StringBuilder result, Map<String, ?> context) {
        if (context == null || context.isEmpty()) return;

        Map<String, Object> allowed = new LinkedHashMap<>();

        context.forEach((key, contextValue) -> {
            if (key != null
                    && CONTEXT_ALLOWLIST.contains(key)
                    && allowed.size() < MAX_CONTEXT_ENTRIES) {
                allowed.put(key, contextValue);
            }
        });

        if (!allowed.isEmpty()) {
            result.append("<b>Context:</b> ");

            allowed.forEach((key, entryValue) ->
                    result.append(escape(limit(key, MAX_CONTEXT_KEY_LENGTH)))
                            .append("=")
                            .append(escape(limit(
                                    sanitize(String.valueOf(entryValue)),
                                    MAX_CONTEXT_VALUE_LENGTH
                            )))
                            .append("; ")
            );

            result.append("\n");
        }
    }

    @Scheduled(fixedDelayString = "${app.telegram.error-state-cleanup-seconds:3600}000")
    public void cleanupExpiredStates() {
        Instant cutoff = clock.instant().minusSeconds(Math.max(1, properties.getTelegram().getErrorStateTtlSeconds()));
        recentErrors.forEach((fingerprint, state) -> {
            synchronized (state) {
                if (!state.inFlight && state.lastTouched != null && state.lastTouched.isBefore(cutoff)) {
                    recentErrors.remove(fingerprint, state);
                }
            }
        });
    }

    int trackedErrorCount() { return recentErrors.size(); }

    private static StackTraceElement firstApplicationFrame(Throwable error) {
        for (StackTraceElement frame : error.getStackTrace()) if (frame.getClassName().startsWith("com.secureclipboard.")) return frame;
        return error.getStackTrace().length == 0 ? null : error.getStackTrace()[0];
    }
    private static String stackTrace(Throwable error) { StringWriter output = new StringWriter(); error.printStackTrace(new PrintWriter(output)); return output.toString(); }
    private static String sanitize(String value) {
        if (value == null || value.isBlank()) return "(no message)";
        String sanitized = KEY_VALUE_SECRET.matcher(value).replaceAll("$1$2[REDACTED]");
        sanitized = JSON_SECRET.matcher(sanitized).replaceAll("$1[REDACTED]");
        sanitized = URL_SECRET.matcher(sanitized).replaceAll("$1[REDACTED]");
        sanitized = BEARER_TOKEN.matcher(sanitized).replaceAll("Bearer [REDACTED]");
        return EMAIL_ADDRESS.matcher(sanitized).replaceAll("[REDACTED_EMAIL]");
    }
    private static String escape(String value) { return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); }
    private static String escapeLimited(String value, int limit) {
        StringBuilder escaped = new StringBuilder(Math.min(value.length(), limit));
        for (int index = 0; index < value.length();) {
            int codePoint = value.codePointAt(index);
            String encoded = escape(new String(Character.toChars(codePoint)));
            if (escaped.length() + encoded.length() > limit) break;
            escaped.append(encoded);
            index += Character.charCount(codePoint);
        }
        return escaped.toString();
    }
    private static String limit(String value, int length) { return value.length() <= length ? value : value.substring(0, Math.max(0, length - 24)) + "… truncated for Telegram"; }

    private static final class NotificationState {
        private Instant lastAttempt;
        private Instant lastSent;
        private Instant lastTouched;
        private boolean inFlight;
        private long suppressed;
    }
    private record Reservation(boolean send, NotificationState state, long suppressedCount) {
        private static Reservation skip() { return new Reservation(false, null, 0); }
    }
}
