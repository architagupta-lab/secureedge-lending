package in.secureedge.lending.platform.audit.controller;

import in.secureedge.lending.platform.audit.api.AuditEntryDto;
import in.secureedge.lending.platform.audit.service.AuditQueryFacade;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.dto.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** GET /api/v1/audit?entityType=&entityId= (Blueprint 9.1). */
@RestController
@RequestMapping("/api/v1/audit")
@RequiredArgsConstructor
class AuditController {

    private final AuditQueryFacade audit;

    @GetMapping
    @PreAuthorize("hasAuthority('AUDIT:VIEW')")
    ApiResponse<PageResponse<AuditEntryDto>> search(@RequestParam String entityType,
            @RequestParam(required = false) Long entityId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(PageResponse.of(audit.search(entityType, entityId, PageRequest.of(page, Math.min(size, 100)))));
    }
}
