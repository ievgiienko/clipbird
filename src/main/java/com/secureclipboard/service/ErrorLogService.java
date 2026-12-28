package com.secureclipboard.service;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import com.secureclipboard.domain.ErrorLog;
import com.secureclipboard.domain.User;
import com.secureclipboard.repository.ErrorLogRepository;
import com.secureclipboard.repository.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.env.Environment;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Instant;
import java.util.*;

@Service
public class ErrorLogService {

    private static final Set<String> SENSITIVE_NAMES = Set.of(
            "password", "passwd", "token", "access_token", "refresh_token",
            "secret", "api_key", "apikey", "authorization", "cookie",
            "session", "credential", "bot_token", "transfercode", "transfer_code",
            "clipboardcode", "clipboard_code",
            "filecode", "file_code"
    );
    private static final int MAX_MESSAGE_LENGTH = 2000;

    private final ErrorLogRepository errorLogRepository;
    private final UserRepository userRepository;
    private final ObjectMapper objectMapper;
    private final Environment environment;

    public ErrorLogService(
            ErrorLogRepository errorLogRepository,
            UserRepository userRepository,
            ObjectMapper objectMapper,
            Environment environment
    ) {
        this.errorLogRepository = errorLogRepository;
        this.userRepository = userRepository;
        this.objectMapper = objectMapper;
        this.environment = environment;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(Exception exception, HttpServletRequest request) {
        record(exception, request, null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(
            Exception exception,
            HttpServletRequest request,
            String context
    ) {
        ErrorLog entry = new ErrorLog();
        entry.setOccurredAt(Instant.now());
        entry.setExceptionType(exception.getClass().getName());

        String message = sanitize(exception.getMessage());
        entry.setMessage(truncate(message, MAX_MESSAGE_LENGTH));

        entry.setStackTrace(buildStackTrace(exception));
        entry.setCauseChain(buildCauseChain(exception));
        setSourceLocation(entry, exception);

        if (request != null) {
            entry.setHttpMethod(request.getMethod());
            entry.setRequestUri(sanitizeRequestUri(request.getRequestURI()));
            entry.setRequestParameters(serialize(sanitizeParameters(request)));
        }

        Authentication authentication =
                SecurityContextHolder.getContext().getAuthentication();

        if (authentication != null
                && authentication.isAuthenticated()
                && !"anonymousUser".equals(authentication.getPrincipal())) {
            userRepository.findByEmail(authentication.getName()).ifPresent(user -> {
                entry.setUserId(user.getId());
                entry.setUserEmail(user.getEmail());
            });
        }

        entry.setEnvironment(String.join(",", environment.getActiveProfiles()));

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("application", "secure-clipboard");
        metadata.put("activeProfiles", environment.getActiveProfiles());

        if (context != null && !context.isBlank()) {
            metadata.put("context", sanitize(context));
        }

        entry.setMetadata(serialize(metadata));

        errorLogRepository.save(entry);
    }

    private String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }

        return value.substring(0, maxLength);
    }

    @Transactional(readOnly = true)
    public Page<ErrorLog> findAll(Pageable pageable) {
        return errorLogRepository.findAll(pageable);
    }

    @Transactional(readOnly = true)
    public Optional<ErrorLog> findById(Long id) {
        return errorLogRepository.findById(id);
    }

    private Map<String, Object> sanitizeParameters(HttpServletRequest request) {
        Map<String, Object> result = new LinkedHashMap<>();

        request.getParameterMap().forEach((name, values) -> {
            String normalized = name.toLowerCase(Locale.ROOT);

            boolean sensitive = SENSITIVE_NAMES.stream()
                    .anyMatch(normalized::contains);

            if (sensitive) {
                result.put(name, "[REDACTED]");
            } else {
                result.put(name, Arrays.stream(values)
                        .map(this::sanitize)
                        .toList());
            }
        });

        return result;
    }

    private String buildStackTrace(Exception exception) {
        StringWriter writer = new StringWriter();
        exception.printStackTrace(new PrintWriter(writer));
        return sanitize(writer.toString());
    }

    private String buildCauseChain(Throwable exception) {
        StringBuilder result = new StringBuilder();
        Set<Throwable> visited =
                Collections.newSetFromMap(new IdentityHashMap<>());

        Throwable current = exception.getCause();

        while (current != null && visited.add(current)) {
            if (!result.isEmpty()) {
                result.append("\n\n");
            }

            result.append(current.getClass().getName());

            if (current.getMessage() != null) {
                result.append(": ").append(current.getMessage());
            }

            current = current.getCause();
        }

        return sanitize(result.toString());
    }

    private String serialize(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            return "{}";
        }
    }

    private String sanitize(String value) {
        if (value == null) {
            return null;
        }

        return value.replaceAll(
                "(?i)([\"']?(?:password|passwd|token|secret|api[_-]?key"
                        + "|authorization|cookie|session|credential|transfer[_-]?code|clipboard[_-]?code|file[_-]?code|private[_-]?key)"
                        + "[\"']?\\s*[:=]\\s*)"
                        + "(\"[^\"]*\"|'[^']*'|[^,;\\r\\n}]+)",
                "$1[REDACTED]"
        );
    }
    private String sanitizeRequestUri(String uri) {
        if (uri == null) {
            return null;
        }

        return uri
                .replaceAll("(?i)(/api/clipboards/)[^/]+", "$1[REDACTED]")
                .replaceAll("(?i)(/files/)[^/]+", "$1[REDACTED]")
                .replaceAll("(?i)(/api/transfers/)[^/]+", "$1[REDACTED]");
    }

    private void setSourceLocation(ErrorLog entry, Throwable exception) {
        Set<Throwable> visited =
                Collections.newSetFromMap(new IdentityHashMap<>());

        Throwable current = exception;

        while (current != null && visited.add(current)) {
            for (StackTraceElement frame : current.getStackTrace()) {
                String className = frame.getClassName();

                if (className.equals("com.secureclipboard")
                        || className.startsWith("com.secureclipboard.")) {
                    entry.setSourceClass(className);
                    entry.setSourceMethod(frame.getMethodName());
                    entry.setSourceFile(frame.getFileName());
                    return;
                }
            }

            current = current.getCause();
        }
    }
}
