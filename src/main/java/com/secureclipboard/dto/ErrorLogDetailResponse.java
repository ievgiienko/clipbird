
package com.secureclipboard.dto;

import com.secureclipboard.domain.ErrorLog;
import java.time.Instant;

public record ErrorLogDetailResponse(
        Long id,
        Instant occurredAt,
        String exceptionType,
        String sourceClass,
        String sourceMethod,
        String sourceFile,
        String message,
        String stackTrace,
        String causeChain,
        String httpMethod,
        String requestUri,
        String requestParameters,
        Long userId,
        String userEmail,
        String environment,
        String metadata
) {
    public static ErrorLogDetailResponse from(ErrorLog log) {
        return new ErrorLogDetailResponse(
                log.getId(),
                log.getOccurredAt(),
                log.getExceptionType(),
                log.getSourceClass(),
                log.getSourceMethod(),
                log.getSourceFile(),
                log.getMessage(),
                log.getStackTrace(),
                log.getCauseChain(),
                log.getHttpMethod(),
                log.getRequestUri(),
                log.getRequestParameters(),
                log.getUserId(),
                log.getUserEmail(),
                log.getEnvironment(),
                log.getMetadata()
        );
    }
}
