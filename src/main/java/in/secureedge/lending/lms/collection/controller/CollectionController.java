package in.secureedge.lending.lms.collection.controller;

import in.secureedge.lending.lms.collection.service.CollectionService;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Collections (Blueprint 9.3 /collections/*). */
@Tag(name = "LMS - Collections")
@RestController
@RequestMapping("/api/v1/lms/collections")
@RequiredArgsConstructor
class CollectionController {

    private final CollectionService service;

    record ActivityRequest(@NotBlank @Pattern(regexp = "CALL|VISIT|PTP|NOTE") String type,
            @Size(max = 40) String outcome, @Size(max = 500) String remarks, LocalDate ptpDate,
            @DecimalMin("1.00") BigDecimal ptpAmount) {
    }

    record ReassignRequest(@NotNull Long agentId) {
    }

    record ReceiptRequest(@NotNull @DecimalMin("1.00") BigDecimal amount, @NotBlank @Pattern(regexp = "CASH|CHEQUE|UPI") String mode,
            @Size(max = 60) String externalRef) {
    }

    @GetMapping("/my-cases")
    @PreAuthorize("hasAuthority('LMS_COLLECTION:WORK')")
    ApiResponse<List<Map<String, Object>>> myCases() {
        return ApiResponse.ok(service.myCases(CurrentUser.required()));
    }

    @GetMapping("/cases")
    @PreAuthorize("hasAuthority('LMS_COLLECTION:MANAGE')")
    ApiResponse<List<Map<String, Object>>> cases(@RequestParam(required = false) String status,
            @RequestParam(required = false) String bucket, @RequestParam(required = false) Long agentId) {
        return ApiResponse.ok(service.cases(status, bucket, agentId, CurrentUser.required()));
    }

    @GetMapping("/agents")
    @PreAuthorize("hasAuthority('LMS_COLLECTION:MANAGE')")
    ApiResponse<List<Map<String, Object>>> agents() {
        return ApiResponse.ok(service.agents(CurrentUser.required()));
    }

    @GetMapping("/cases/{id}")
    @PreAuthorize("hasAuthority('LMS_COLLECTION:WORK') or hasAuthority('LMS_COLLECTION:MANAGE')")
    ApiResponse<Map<String, Object>> get(@PathVariable Long id) {
        return ApiResponse.ok(service.caseView(id, CurrentUser.required()));
    }

    @Operation(summary = "Log a call / visit / promise-to-pay (08:00-19:00 IST, daily contact cap)")
    @PostMapping("/cases/{id}/activities")
    @PreAuthorize("hasAuthority('LMS_COLLECTION:WORK')")
    ApiResponse<Map<String, Object>> activity(@PathVariable Long id, @Valid @RequestBody ActivityRequest r) {
        return ApiResponse.ok(service.recordActivity(id, r.type(), r.outcome(), r.remarks(), r.ptpDate(), r.ptpAmount(),
                CurrentUser.required()));
    }

    @PostMapping("/cases/{id}/reassign")
    @PreAuthorize("hasAuthority('LMS_COLLECTION:MANAGE')")
    ApiResponse<Map<String, Object>> reassign(@PathVariable Long id, @Valid @RequestBody ReassignRequest r) {
        return ApiResponse.ok(service.reassign(id, r.agentId(), CurrentUser.required()));
    }

    @Operation(summary = "Field collection receipt on an allocated case (Idempotency-Key)")
    @PostMapping("/cases/{id}/receipts")
    @PreAuthorize("hasAuthority('LMS_COLLECTION:WORK')")
    ApiResponse<Map<String, Object>> receipt(@PathVariable Long id, @Valid @RequestBody ReceiptRequest r,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        if (key == null || key.isBlank()) {
            throw new BusinessException("COL-106", "Idempotency-Key header required");
        }
        return ApiResponse.ok(service.fieldReceipt(id, r.amount(), r.mode(), r.externalRef(), key, CurrentUser.required()));
    }

    @Operation(summary = "Send pending reminder SMS now (only inside the permitted window)")
    @PostMapping("/reminders/dispatch")
    @PreAuthorize("hasAuthority('LMS_COLLECTION:MANAGE')")
    ApiResponse<Map<String, Integer>> dispatch() {
        return ApiResponse.ok(Map.of("sent", service.dispatchReminders()));
    }
}
