package in.secureedge.lending.lms.assetclassification.controller;

import in.secureedge.lending.lms.assetclassification.service.NpaActionService;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** LOSS marking / technical write-off with maker-checker. */
@Tag(name = "LMS - NPA actions")
@RestController
@RequestMapping("/api/v1/lms/loan-accounts/{id}/npa-actions")
@RequiredArgsConstructor
class NpaActionController {

    private final NpaActionService service;

    record ActionRequest(@NotBlank @Pattern(regexp = "MARK_LOSS|WRITE_OFF") String action,
            @NotBlank @Size(min = 10, max = 500) String reason) {
    }

    @GetMapping
    @PreAuthorize("hasAuthority('LMS_LOAN:VIEW')")
    ApiResponse<List<Map<String, Object>>> list(@PathVariable Long id) {
        return ApiResponse.ok(service.list(id));
    }

    @Operation(summary = "Request LOSS marking or write-off (maker)")
    @PostMapping
    @PreAuthorize("hasAuthority('LMS_NPA:REQUEST')")
    ApiResponse<Map<String, Object>> request(@PathVariable Long id, @Valid @RequestBody ActionRequest r) {
        return ApiResponse.ok(service.request(id, r.action(), r.reason(), CurrentUser.required()));
    }

    @Operation(summary = "Approve (checker, not the requester)")
    @PostMapping("/{rid}/approve")
    @PreAuthorize("hasAuthority('LMS_NPA:APPROVE')")
    ApiResponse<Map<String, Object>> approve(@PathVariable Long id, @PathVariable Long rid) {
        return ApiResponse.ok(service.approve(id, rid, CurrentUser.required()));
    }
}
