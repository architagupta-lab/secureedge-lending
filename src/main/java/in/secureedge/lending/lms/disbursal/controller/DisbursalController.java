package in.secureedge.lending.lms.disbursal.controller;

import in.secureedge.lending.lms.disbursal.service.DisbursalService;
import in.secureedge.lending.lms.disbursal.model.Disbursal;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** POST /loan-accounts/{id}/disbursals (Blueprint 9.3) - requires an Idempotency-Key header (rule 7.4.8). */
@Tag(name = "LMS - Disbursal")
@RestController
@RequestMapping("/api/v1/lms/loan-accounts/{id}/disbursals")
@RequiredArgsConstructor
class DisbursalController {

    private final DisbursalService service;

    record DisbursalRequest(@DecimalMin("1.00") BigDecimal amount,
            @NotBlank @Pattern(regexp = "CBS_CREDIT|NEFT|RTGS|IMPS") String mode) {
    }

    record DisbursalView(Long id, int trancheNo, BigDecimal amount, BigDecimal netAmount, String mode, String status,
            String utr, LocalDate valueDate, String failureReason) {
        static DisbursalView of(Disbursal d) {
            return new DisbursalView(d.getId(), d.getTrancheNo(), d.getAmount(), d.netAmount(), d.getMode(), d.getStatus(),
                    d.getUtr(), d.getValueDate(), d.getFailureReason());
        }
    }

    @Operation(summary = "Request disbursal (full or tranche); payout via CBS outbox")
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('LMS_DISBURSAL:CREATE')")
    ApiResponse<DisbursalView> request(@PathVariable Long id, @Valid @RequestBody DisbursalRequest r,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        if (key == null || key.isBlank() || key.length() > 80) {
            throw new BusinessException("DSB-100", "Idempotency-Key header (1-80 characters) is required");
        }
        return ApiResponse.ok(DisbursalView.of(service.request(id, r.amount(), r.mode(), key, CurrentUser.required())));
    }
}
