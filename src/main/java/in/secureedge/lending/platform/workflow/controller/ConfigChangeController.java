package in.secureedge.lending.platform.workflow.controller;

import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.workflow.api.ConfigChangeDto;
import in.secureedge.lending.platform.workflow.service.ConfigChangeService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Checker inbox for admin configuration changes (maker-checker): /api/v1/admin/config-changes. */
@RestController
@RequestMapping("/api/v1/admin/config-changes")
@RequiredArgsConstructor
class ConfigChangeController {

    private final ConfigChangeService changes;

    record Decision(@Size(max = 300) String remarks) {
    }

    /** @param status PENDING, APPROVED, REJECTED or CANCELLED (all when omitted) */
    @GetMapping
    @PreAuthorize("hasAuthority('ADMIN_CONFIG:VIEW')")
    ApiResponse<List<ConfigChangeDto>> list(@RequestParam(required = false) String status,
            @RequestParam(required = false) String type) {
        return ApiResponse.ok(changes.list(status, type));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('ADMIN_CONFIG:VIEW')")
    ApiResponse<ConfigChangeDto> get(@PathVariable Long id) {
        return ApiResponse.ok(changes.get(id));
    }

    /** Applies the change. The requester cannot approve their own change (CFG-103). */
    @PostMapping("/{id}/approve")
    @PreAuthorize("hasAuthority('ADMIN_CONFIG:APPROVE')")
    ApiResponse<ConfigChangeDto> approve(@PathVariable Long id, @Valid @RequestBody(required = false) Decision body) {
        return ApiResponse.ok(changes.approve(id, body == null ? null : body.remarks(), CurrentUser.required()));
    }

    /** Rejects the change (or withdraws it, when the requester does it). Remarks are required. */
    @PostMapping("/{id}/reject")
    @PreAuthorize("hasAuthority('ADMIN_CONFIG:APPROVE')")
    ApiResponse<ConfigChangeDto> reject(@PathVariable Long id, @Valid @RequestBody Decision body) {
        return ApiResponse.ok(changes.reject(id, body.remarks(), CurrentUser.required()));
    }
}
