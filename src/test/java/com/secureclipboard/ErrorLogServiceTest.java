
package com.secureclipboard;

import com.secureclipboard.domain.ErrorLog;
import com.secureclipboard.repository.ErrorLogRepository;
import com.secureclipboard.repository.UserRepository;
import com.secureclipboard.service.ErrorLogService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ErrorLogServiceTest {

    private ErrorLogRepository errorLogRepository;
    private UserRepository userRepository;
    private Environment environment;
    private ErrorLogService errorLogService;
    private HttpServletRequest request;

    @BeforeEach
    void setUp() {
        errorLogRepository = mock(ErrorLogRepository.class);
        userRepository = mock(UserRepository.class);
        environment = mock(Environment.class);
        request = mock(HttpServletRequest.class);

        errorLogService = new ErrorLogService(
                errorLogRepository,
                userRepository,
                new ObjectMapper(),
                environment
        );

        when(environment.getActiveProfiles()).thenReturn(new String[]{"test"});
        when(request.getMethod()).thenReturn("GET");
        when(request.getRequestURI()).thenReturn("/api/test");
        when(request.getParameterMap()).thenReturn(Map.of());

        SecurityContextHolder.clearContext();
    }

    @Test
    void recordShouldSaveExceptionDetails() {
        RuntimeException exception =
                new RuntimeException("Something went wrong");

        errorLogService.record(exception, request);

        verify(errorLogRepository).save(any(ErrorLog.class));
    }

    @Test
    void recordShouldSaveHttpRequestDetails() {
        RuntimeException exception =
                new RuntimeException("Test exception");

        errorLogService.record(exception, request);

        var captor = org.mockito.ArgumentCaptor.forClass(ErrorLog.class);
        verify(errorLogRepository).save(captor.capture());

        ErrorLog saved = captor.getValue();

        assertEquals("GET", saved.getHttpMethod());
        assertEquals("/api/test", saved.getRequestUri());
    }

    @Test
    void recordShouldSanitizeSensitiveParameters() {
        when(request.getParameterMap()).thenReturn(Map.of(
                "password", new String[]{"my-secret-password"},
                "access_token", new String[]{"my-secret-token"},
                "name", new String[]{"test-user"}
        ));

        errorLogService.record(
                new RuntimeException("Test exception"),
                request
        );

        var captor = org.mockito.ArgumentCaptor.forClass(ErrorLog.class);
        verify(errorLogRepository).save(captor.capture());

        String parameters = captor.getValue().getRequestParameters();

        assertTrue(parameters.contains("[REDACTED]"));
        assertFalse(parameters.contains("my-secret-password"));
        assertFalse(parameters.contains("my-secret-token"));
        assertTrue(parameters.contains("test-user"));
    }

    @Test
    void recordShouldSanitizeExceptionMessage() {
        RuntimeException exception = new RuntimeException(
                "password=my-secret-password"
        );

        errorLogService.record(exception, request);

        var captor = org.mockito.ArgumentCaptor.forClass(ErrorLog.class);
        verify(errorLogRepository).save(captor.capture());

        assertFalse(
                captor.getValue().getMessage().contains("my-secret-password")
        );
    }

    @Test
    void recordShouldSaveStackTraceAndCauseChain() {
        IllegalStateException cause =
                new IllegalStateException("Root cause");

        RuntimeException exception =
                new RuntimeException("Outer exception", cause);

        errorLogService.record(exception, request);

        var captor = org.mockito.ArgumentCaptor.forClass(ErrorLog.class);
        verify(errorLogRepository).save(captor.capture());

        ErrorLog saved = captor.getValue();

        assertNotNull(saved.getStackTrace());
        assertTrue(saved.getStackTrace().contains("Outer exception"));

        assertNotNull(saved.getCauseChain());
        assertTrue(saved.getCauseChain().contains("Root cause"));
    }

    @Test
    void recordShouldSaveEnvironmentAndMetadata() {
        errorLogService.record(
                new RuntimeException("Test exception"),
                request
        );

        var captor = org.mockito.ArgumentCaptor.forClass(ErrorLog.class);
        verify(errorLogRepository).save(captor.capture());

        ErrorLog saved = captor.getValue();

        assertEquals("test", saved.getEnvironment());
        assertTrue(saved.getMetadata().contains("secure-clipboard"));
    }

    @Test
    void recordShouldTruncateLongExceptionMessage() {
        String longMessage = "x".repeat(3000);

        errorLogService.record(
                new RuntimeException(longMessage),
                request
        );

        var captor = org.mockito.ArgumentCaptor.forClass(ErrorLog.class);
        verify(errorLogRepository).save(captor.capture());

        assertEquals(2000, captor.getValue().getMessage().length());
    }

    @Test
    void recordShouldSupportNullRequest() {
        errorLogService.record(
                new RuntimeException("Background task failed"),
                null,
                "Scheduled task: cleanupExpiredTransfers"
        );

        var captor = org.mockito.ArgumentCaptor.forClass(ErrorLog.class);
        verify(errorLogRepository).save(captor.capture());

        ErrorLog saved = captor.getValue();

        assertNull(saved.getHttpMethod());
        assertNull(saved.getRequestUri());
        assertTrue(saved.getMetadata().contains(
                "Scheduled task: cleanupExpiredTransfers"
        ));
    }

    @Test
    void recordShouldSaveContextInMetadata() {
        errorLogService.record(
                new RuntimeException("WebSocket failure"),
                null,
                "WebSocket message: chunk_uploaded"
        );

        var captor = org.mockito.ArgumentCaptor.forClass(ErrorLog.class);
        verify(errorLogRepository).save(captor.capture());

        assertTrue(captor.getValue().getMetadata()
                .contains("WebSocket message: chunk_uploaded"));
    }

    @Test
    void recordShouldRedactClipboardAndFileCodesFromRequestUri() {
        when(request.getRequestURI()).thenReturn(
                "/api/clipboards/clipboard-secret/files/file-secret"
        );

        errorLogService.record(
                new RuntimeException("Test exception"),
                request
        );

        var captor = org.mockito.ArgumentCaptor.forClass(ErrorLog.class);
        verify(errorLogRepository).save(captor.capture());

        String uri = captor.getValue().getRequestUri();

        assertEquals(
                "/api/clipboards/[REDACTED]/files/[REDACTED]",
                uri
        );
        assertFalse(uri.contains("clipboard-secret"));
        assertFalse(uri.contains("file-secret"));
    }

    @Test
    void recordShouldRedactTransferCodeFromRequestUri() {
        when(request.getRequestURI()).thenReturn(
                "/api/transfers/transfer-secret/chunks/4"
        );

        errorLogService.record(
                new RuntimeException("Test exception"),
                request
        );

        var captor = org.mockito.ArgumentCaptor.forClass(ErrorLog.class);
        verify(errorLogRepository).save(captor.capture());

        String uri = captor.getValue().getRequestUri();

        assertEquals(
                "/api/transfers/[REDACTED]/chunks/4",
                uri
        );
        assertFalse(uri.contains("transfer-secret"));
    }

    @Test
    void recordShouldRedactClipboardTransferAndFileCodesFromParameters() {
        when(request.getParameterMap()).thenReturn(Map.of(
                "clipboardCode", new String[]{"clipboard-secret"},
                "transferCode", new String[]{"transfer-secret"},
                "fileCode", new String[]{"file-secret"},
                "chunkNo", new String[]{"4"}
        ));

        errorLogService.record(
                new RuntimeException("Test exception"),
                request
        );

        var captor = org.mockito.ArgumentCaptor.forClass(ErrorLog.class);
        verify(errorLogRepository).save(captor.capture());

        String parameters = captor.getValue().getRequestParameters();

        assertFalse(parameters.contains("clipboard-secret"));
        assertFalse(parameters.contains("transfer-secret"));
        assertFalse(parameters.contains("file-secret"));

        assertTrue(parameters.contains("[REDACTED]"));
        assertTrue(parameters.contains("4"));
    }

    @Test
    void recordShouldExtractFirstApplicationSourceLocation() {
        RuntimeException exception =
                new RuntimeException("Test exception");

        exception.setStackTrace(new StackTraceElement[]{
                new StackTraceElement(
                        "org.springframework.SomeClass",
                        "invoke",
                        "SomeClass.java",
                        10
                ),
                new StackTraceElement(
                        "com.secureclipboard.service.TransferService",
                        "processChunk",
                        "TransferService.java",
                        42
                ),
                new StackTraceElement(
                        "com.secureclipboard.service.OtherService",
                        "process",
                        "OtherService.java",
                        15
                )
        });

        errorLogService.record(exception, request);

        var captor = org.mockito.ArgumentCaptor.forClass(ErrorLog.class);
        verify(errorLogRepository).save(captor.capture());

        ErrorLog saved = captor.getValue();

        assertEquals(
                "com.secureclipboard.service.TransferService",
                saved.getSourceClass()
        );
        assertEquals("processChunk", saved.getSourceMethod());
        assertEquals("TransferService.java", saved.getSourceFile());
    }

    @Test
    void recordShouldLeaveSourceLocationNullWhenNoApplicationFrameExists() {
        RuntimeException exception =
                new RuntimeException("External failure");

        exception.setStackTrace(new StackTraceElement[]{
                new StackTraceElement(
                        "org.springframework.SomeClass",
                        "invoke",
                        "SomeClass.java",
                        10
                )
        });

        errorLogService.record(exception, request);

        var captor = org.mockito.ArgumentCaptor.forClass(ErrorLog.class);
        verify(errorLogRepository).save(captor.capture());

        ErrorLog saved = captor.getValue();

        assertNull(saved.getSourceClass());
        assertNull(saved.getSourceMethod());
        assertNull(saved.getSourceFile());
    }
}
