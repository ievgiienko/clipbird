package com.secureclipboard.service;

import com.secureclipboard.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** Sends sanitized, rate-limited operational error reports. Never throws. */
@Service
public class ErrorNotificationService {
    private static final Logger log = LoggerFactory.getLogger(ErrorNotificationService.class);
    private static final int TELEGRAM_MESSAGE_LIMIT = 4_000;
    private static final int STACK_TRACE_LIMIT = 2_000;
    private static final Pattern SECRET = Pattern.compile("(?i)(password|passphrase|token|api[_-]?key|authorization|cookie|secret|email)\\s*([=:])\\s*([^\\s,;]+)");
    private static final Pattern SENSITIVE_KEY = Pattern.compile("(?i)(password|passphrase|token|api[_-]?key|authorization|cookie|secret|email)");
    private static final Pattern EMAIL_ADDRESS = Pattern.compile("(?i)\\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}\\b");

    private final AppProperties properties;
    private final List<TelegramMessageSender> senders;
    private final Clock clock;
    private final Map<String, NotificationState> recentErrors = new ConcurrentHashMap<>();

    public ErrorNotificationService(AppProperties properties, List<TelegramMessageSender> senders, Clock clock) {
        this.properties = properties;
        this.senders = senders;
        this.clock = clock;
    }

    public void report(Throwable error, String origin, Map<String, ?> context) {
        try {
            if (error == null || !properties.getTelegram().isEnabled() || properties.getTelegram().getAlertChatId() == null || senders.isEmpty()) return;
            Instant now = clock.instant();
            String fingerprint = error.getClass().getName() + "|" + safe(error.getMessage()) + "|" + origin;
            NotificationDecision decision = shouldSend(fingerprint, now);
            if (!decision.send()) { log.debug("Suppressed repeated error notification: {}", fingerprint); return; }
            String message = buildMessage(error, origin, context, now, decision.suppressedCount());
            for (TelegramMessageSender sender : senders) {
                try { sender.sendMessage(properties.getTelegram().getAlertChatId(), message); }
                catch (Exception notificationFailure) { log.error("Failed to send Telegram error notification", notificationFailure); }
            }
        } catch (Exception reportingFailure) {
            log.error("Failed while preparing Telegram error notification", reportingFailure);
        }
    }

    private NotificationDecision shouldSend(String fingerprint, Instant now) {
        long throttleSeconds = Math.max(1, properties.getTelegram().getErrorThrottleSeconds());
        NotificationState state = recentErrors.computeIfAbsent(fingerprint, ignored -> new NotificationState());
        synchronized (state) {
            if (state.lastSent != null && now.isBefore(state.lastSent.plusSeconds(throttleSeconds))) { state.suppressed++; return new NotificationDecision(false, 0); }
            long suppressed = state.suppressed;
            state.lastSent = now;
            state.suppressed = 0;
            return new NotificationDecision(true, suppressed);
        }
    }

    private String buildMessage(Throwable error, String origin, Map<String, ?> context, Instant timestamp, long suppressedCount) {
        StringBuilder result = new StringBuilder("<b>Clipbird production error</b>\n")
                .append("<b>Time:</b> ").append(escape(timestamp.toString())).append("\n")
                .append("<b>Type:</b> ").append(escape(error.getClass().getName())).append("\n")
                .append("<b>Message:</b> ").append(escape(safe(error.getMessage()))).append("\n")
                .append("<b>Origin:</b> ").append(escape(safe(origin))).append("\n");
        StackTraceElement source = firstApplicationFrame(error);
        if (source != null) result.append("<b>Source:</b> ").append(escape(source.toString())).append("\n");
        if (suppressedCount > 0) result.append("<b>Repeated:</b> ").append(suppressedCount).append(" identical error(s) were suppressed\n");
        appendContext(result, context);
        result.append("<b>Stack trace:</b>\n<pre>").append(escape(truncate(safe(stackTrace(error)), STACK_TRACE_LIMIT))).append("</pre>");
        return truncate(result.toString(), TELEGRAM_MESSAGE_LIMIT);
    }

    private void appendContext(StringBuilder result, Map<String, ?> context) {
        if (context == null || context.isEmpty()) return;
        Map<String, Object> safeContext = new LinkedHashMap<>();
        context.forEach((key, value) -> { if (key != null && !SENSITIVE_KEY.matcher(key).find()) safeContext.put(key, value); });
        if (!safeContext.isEmpty()) {
            result.append("<b>Context:</b> ");
            safeContext.forEach((key, value) -> result.append(escape(key)).append("=").append(escape(safe(String.valueOf(value)))).append("; "));
            result.append("\n");
        }
    }
    private static StackTraceElement firstApplicationFrame(Throwable error) { for (StackTraceElement frame : error.getStackTrace()) if (frame.getClassName().startsWith("com.secureclipboard.")) return frame; return error.getStackTrace().length == 0 ? null : error.getStackTrace()[0]; }
    private static String stackTrace(Throwable error) { StringWriter output = new StringWriter(); error.printStackTrace(new PrintWriter(output)); return output.toString(); }
    private static String safe(String value) { if (value == null || value.isBlank()) return "(no message)"; return EMAIL_ADDRESS.matcher(SECRET.matcher(value).replaceAll("$1$2[REDACTED]")).replaceAll("[REDACTED_EMAIL]"); }
    private static String escape(String value) { return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); }
    private static String truncate(String value, int limit) { return value.length() <= limit ? value : value.substring(0, limit - 24) + "\n… truncated for Telegram"; }
    private static final class NotificationState { private Instant lastSent; private long suppressed; }
    private record NotificationDecision(boolean send, long suppressedCount) { }
}
