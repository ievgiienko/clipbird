
package com.secureclipboard.controller;

import com.secureclipboard.dto.ErrorLogDetailResponse;
import com.secureclipboard.dto.ErrorLogSummaryResponse;
import com.secureclipboard.service.ErrorLogService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/logs")
public class AdminLogController {

    private final ErrorLogService errorLogService;

    public AdminLogController(ErrorLogService errorLogService) {
        this.errorLogService = errorLogService;
    }
    @GetMapping
    public Page<ErrorLogSummaryResponse> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "desc") String direction
    ) {
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(size, 100));

        Sort.Direction sortDirection = "asc".equalsIgnoreCase(direction)
                ? Sort.Direction.ASC
                : Sort.Direction.DESC;

        var pageable = PageRequest.of(
                safePage,
                safeSize,
                Sort.by(
                        new Sort.Order(sortDirection, "occurredAt"),
                        new Sort.Order(sortDirection, "id")
                )
        );

        return errorLogService.findAll(pageable)
                .map(ErrorLogSummaryResponse::from);
    }

    @GetMapping("/{id}")
    public ResponseEntity<ErrorLogDetailResponse> detail(@PathVariable Long id) {
        return errorLogService.findById(id)
                .map(ErrorLogDetailResponse::from)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
