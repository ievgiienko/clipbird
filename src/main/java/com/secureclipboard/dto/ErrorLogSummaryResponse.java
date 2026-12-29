
package com.secureclipboard.dto;

import com.secureclipboard.domain.ErrorLog;
import java.time.Instant;

public record ErrorLogSummaryResponse(
        Long id,
        Instant occurredAt,
        String exceptionType,
        String message,
        String httpMethod,
        String requestUri,
        String userEmail
) {
    public static ErrorLogSummaryResponse from(ErrorLog log) {
        return new ErrorLogSummaryResponse(
                log.getId(),
                log.getOccurredAt(),
                log.getExceptionType(),
                log.getMessage(),
                log.getHttpMethod(),
                log.getRequestUri(),
                log.getUserEmail()
        );
    }
}
