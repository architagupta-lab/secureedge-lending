package in.secureedge.lending.lms.servicing.controller;

import in.secureedge.lending.lms.servicing.service.ServicingService;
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
import org.springframework.web.bind.annotation.RestController;

/** Blueprint 9.3: GET /foreclosure-quote, POST /prepayments, POST /foreclosure. */
@Tag(name = "LMS - Servicing")
@RestController
@RequestMapping("/api/v1/lms/loan-accounts/{id}")
@RequiredArgsConstructor
class ServicingController {

    private final ServicingService servicing;

    record ForecloseRequest(@NotNull Long quoteId, @NotNull @DecimalMin("1.00") BigDecimal amount,
            @NotBlank @Pattern(regexp = "CASH|CHEQUE|NEFT|UPI|ONLINE") String mode, @Size(max = 60) String externalRef) {
    }

    record PrepayRequest(@NotNull @DecimalMin("1.00") BigDecimal amount,
            @NotBlank @Pattern(regexp = "REDUCE_EMI|REDUCE_TENURE") String option) {
    }

    @Operation(summary = "Foreclosure quote for today (stored; valid today only)")
    @PostMapping("/foreclosure-quote")
    @PreAuthorize("hasAuthority('LMS_SERVICING:QUOTE')")
    ApiResponse<Map<String, Object>> quote(@PathVariable Long id) {
        return ApiResponse.ok(servicing.quote(id, CurrentUser.required()));
    }

    @Operation(summary = "Foreclose against today's quote (Idempotency-Key)")
    @PostMapping("/foreclosure")
    @PreAuthorize("hasAuthority('LMS_SERVICING:FORECLOSE')")
    ApiResponse<Map<String, Object>> foreclose(@PathVariable Long id, @Valid @RequestBody ForecloseRequest r,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(servicing.foreclose(id, r.quoteId(), r.amount(), r.mode(), r.externalRef(), requireKey(key),
                CurrentUser.required()));
    }

    @Operation(summary = "Part-prepayment with reduce-EMI or reduce-tenure (Idempotency-Key)")
    @PostMapping("/prepayments")
    @PreAuthorize("hasAuthority('LMS_SERVICING:PREPAY')")
    ApiResponse<Map<String, Object>> prepay(@PathVariable Long id, @Valid @RequestBody PrepayRequest r,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(servicing.prepay(id, r.amount(), r.option(), requireKey(key), CurrentUser.required()));
    }

    record RestructureRequest(@DecimalMin("0.0") BigDecimal roi, @NotNull Integer amortisingInstallments,
            @NotNull Integer interestOnlyMonths, @NotBlank @Size(min = 10, max = 500) String reason) {
    }

    @Operation(summary = "Request a restructure (maker) - returns the preview")
    @PostMapping("/restructure-requests")
    @PreAuthorize("hasAuthority('LMS_RESTRUCTURE:REQUEST')")
    ApiResponse<Map<String, Object>> requestRestructure(@PathVariable Long id, @Valid @RequestBody RestructureRequest r) {
        return ApiResponse.ok(servicing.requestRestructure(id, r.roi(), r.amortisingInstallments(), r.interestOnlyMonths(),
                r.reason(), CurrentUser.required()));
    }

    @GetMapping("/restructure-requests")
    @PreAuthorize("hasAuthority('LMS_LOAN:VIEW')")
    ApiResponse<List<Map<String, Object>>> restructureRequests(@PathVariable Long id) {
        return ApiResponse.ok(servicing.restructureRequests(id));
    }

    @Operation(summary = "Approve a restructure (checker, not the requester)")
    @PostMapping("/restructure-requests/{rid}/approve")
    @PreAuthorize("hasAuthority('LMS_RESTRUCTURE:APPROVE')")
    ApiResponse<Map<String, Object>> approveRestructure(@PathVariable Long id, @PathVariable Long rid) {
        return ApiResponse.ok(servicing.approveRestructure(id, rid, CurrentUser.required()));
    }

    @GetMapping("/modifications")
    @PreAuthorize("hasAuthority('LMS_LOAN:VIEW')")
    ApiResponse<List<Map<String, Object>>> modifications(@PathVariable Long id) {
        return ApiResponse.ok(servicing.modifications(id));
    }

    private static String requireKey(String key) {
        if (key == null || key.isBlank() || key.length() > 80) {
            throw new BusinessException("SRV-107", "Idempotency-Key header (1-80 characters) is required");
        }
        return key;
    }
}
