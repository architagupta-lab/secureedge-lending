package in.secureedge.lending.los.credit.controller;

import in.secureedge.lending.los.credit.service.CreditService;
import in.secureedge.lending.los.credit.dto.CreditViews;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Credit assessment APIs (Blueprint 9.2: /bureau-pull, /eligibility). */
@Tag(name = "LOS - Credit assessment")
@RestController
@RequestMapping("/api/v1/los/applications/{id}")
@RequiredArgsConstructor
class CreditController {

    private final CreditService credit;

    record ConsentRequest(@NotNull Long applicantId, @NotBlank @Pattern(regexp = "OTP|SIGNED_FORM|DIGITAL") String mode,
            @Size(max = 100) String reference) {
    }

    record ApplicantRequest(@NotNull Long applicantId) {
    }

    record DeclaredObligationRequest(@NotNull Long applicantId, @NotBlank @Size(max = 100) String lender,
            @NotBlank @Size(max = 40) String loanType, @NotNull @jakarta.validation.constraints.Positive BigDecimal emi,
            @jakarta.validation.constraints.PositiveOrZero BigDecimal outstanding, @Size(max = 300) String remarks) {
    }

    record ObligationRequest(boolean considered, @Size(max = 300) String reason) {
    }

    record CollateralRequest(@NotBlank @Pattern(regexp = "PROPERTY|GOLD|VEHICLE|FD") String type,
            @NotBlank @Size(max = 300) String description,
            @NotNull @DecimalMin("1.00") @Digits(integer = 16, fraction = 2) BigDecimal marketValue,
            @NotNull LocalDate valuationDate, @NotBlank @Size(max = 150) String valuer) {
    }

    record CompleteRequest(@Size(max = 500) String remarks) {
    }

    record CompleteResponse(String status, CreditViews.Summary credit) {
    }

    @Operation(summary = "Credit assessment summary (bureau, obligations, collateral, eligibility, score)")
    @GetMapping("/credit")
    @PreAuthorize("hasAuthority('LOS_APPLICATION:VIEW') or hasAuthority('LOS_APPLICATION:VIEW_BRANCH')")
    ApiResponse<CreditViews.Summary> summary(@PathVariable Long id) {
        return ApiResponse.ok(credit.summary(id, CurrentUser.required()));
    }

    @Operation(summary = "Record customer consent for bureau pull (DPDP)")
    @PostMapping("/credit/consents")
    @PreAuthorize("hasAuthority('LOS_CREDIT:CONSENT')")
    ApiResponse<CreditViews.Summary> consent(@PathVariable Long id, @Valid @RequestBody ConsentRequest r) {
        var user = CurrentUser.required();
        credit.recordConsent(id, r.applicantId(), r.mode(), r.reference(), user);
        return ApiResponse.ok(credit.summary(id, user));
    }

    @Operation(summary = "Bureau pull for one applicant (reuses a valid report when available)")
    @PostMapping("/bureau-pull")
    @PreAuthorize("hasAuthority('LOS_CREDIT:BUREAU')")
    ApiResponse<CreditViews.Summary> pull(@PathVariable Long id, @Valid @RequestBody ApplicantRequest r) {
        var user = CurrentUser.required();
        credit.pullBureau(id, r.applicantId(), user);
        return ApiResponse.ok(credit.summary(id, user));
    }

    @Operation(summary = "Add an EMI the customer declares that the bureau does not show (counted in FOIR)")
    @PostMapping("/credit/obligations")
    @PreAuthorize("hasAuthority('LOS_CREDIT:BUREAU')")
    ApiResponse<CreditViews.Summary> declare(@PathVariable Long id, @Valid @RequestBody DeclaredObligationRequest r) {
        var user = CurrentUser.required();
        credit.declareObligation(id, r.applicantId(), r.lender(), r.loanType(), r.emi(), r.outstanding(), r.remarks(), user);
        return ApiResponse.ok(credit.summary(id, user));
    }

    @Operation(summary = "Include / exclude an existing obligation from FOIR (reason required to exclude)")
    @PostMapping("/credit/obligations/{obligationId}")
    @PreAuthorize("hasAuthority('LOS_CREDIT:BUREAU')")
    ApiResponse<CreditViews.Summary> obligation(@PathVariable Long id, @PathVariable Long obligationId,
            @Valid @RequestBody ObligationRequest r) {
        var user = CurrentUser.required();
        credit.setObligationConsidered(id, obligationId, r.considered(), r.reason(), user);
        return ApiResponse.ok(credit.summary(id, user));
    }

    @Operation(summary = "Add collateral with valuation")
    @PostMapping("/credit/collaterals")
    @PreAuthorize("hasAuthority('LOS_CREDIT:COLLATERAL')")
    ApiResponse<CreditViews.Summary> collateral(@PathVariable Long id, @Valid @RequestBody CollateralRequest r) {
        var user = CurrentUser.required();
        credit.addCollateral(id, r.type(), r.description(), r.marketValue(), r.valuationDate(), r.valuer(), user);
        return ApiResponse.ok(credit.summary(id, user));
    }

    @Operation(summary = "Run eligibility + scorecard")
    @PostMapping("/eligibility")
    @PreAuthorize("hasAuthority('LOS_CREDIT:ASSESS')")
    ApiResponse<CreditViews.Summary> assess(@PathVariable Long id) {
        var user = CurrentUser.required();
        credit.assess(id, user);
        return ApiResponse.ok(credit.summary(id, user));
    }

    @Operation(summary = "Send to underwriting (or auto-reject on scorecard grade)")
    @PostMapping("/credit/complete")
    @PreAuthorize("hasAuthority('LOS_CREDIT:COMPLETE')")
    ApiResponse<CompleteResponse> complete(@PathVariable Long id, @Valid @RequestBody(required = false) CompleteRequest r) {
        var user = CurrentUser.required();
        String status = credit.complete(id, r == null ? null : r.remarks(), user);
        return ApiResponse.ok(new CompleteResponse(status, credit.summary(id, user)));
    }
}
