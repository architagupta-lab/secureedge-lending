package in.secureedge.lending.los.underwriting.controller;

import in.secureedge.lending.los.underwriting.service.UnderwritingService;
import in.secureedge.lending.los.underwriting.dto.UnderwritingViews;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Underwriting APIs (Blueprint 9.2: /policy-check, /appraisal, /deviations/{devId}/decision). */
@Tag(name = "LOS - Underwriting")
@RestController
@RequestMapping("/api/v1/los/applications/{id}")
@RequiredArgsConstructor
class UnderwritingController {

    private final UnderwritingService uw;

    record JustifyRequest(@NotBlank @Size(min = 10, max = 1000) String justification) {
    }

    record AppraisalRequest(@NotBlank @Pattern(regexp = "APPROVE|REJECT") String recommendation,
            @NotNull @DecimalMin("1.00") BigDecimal recommendedAmount, @Min(1) int recommendedTenure,
            @NotBlank @Size(min = 20, max = 4000) String notes) {
    }

    record DecisionRequest(@NotBlank @Pattern(regexp = "APPROVE|REJECT") String decision,
            @NotBlank @Size(min = 5, max = 500) String remarks) {
    }

    record StatusResponse(String status, UnderwritingViews.Summary underwriting) {
    }

    @Operation(summary = "Policy results, deviations, appraisal note")
    @GetMapping("/underwriting")
    @PreAuthorize("hasAuthority('LOS_APPLICATION:VIEW') or hasAuthority('LOS_APPLICATION:VIEW_BRANCH')")
    ApiResponse<UnderwritingViews.Summary> summary(@PathVariable Long id) {
        return ApiResponse.ok(uw.summary(id, CurrentUser.required()));
    }

    @Operation(summary = "Run policy rules -> results + deviations")
    @PostMapping("/policy-check")
    @PreAuthorize("hasAuthority('LOS_UW:POLICY_CHECK')")
    ApiResponse<UnderwritingViews.Summary> policyCheck(@PathVariable Long id) {
        var user = CurrentUser.required();
        uw.policyCheck(id, user);
        return ApiResponse.ok(uw.summary(id, user));
    }

    @Operation(summary = "Justify a deviation (mitigants)")
    @PostMapping("/deviations/{devId}/justification")
    @PreAuthorize("hasAuthority('LOS_UW:APPRAISE')")
    ApiResponse<UnderwritingViews.Summary> justify(@PathVariable Long id, @PathVariable Long devId,
            @Valid @RequestBody JustifyRequest r) {
        var user = CurrentUser.required();
        uw.justify(id, devId, r.justification(), user);
        return ApiResponse.ok(uw.summary(id, user));
    }

    @Operation(summary = "Appraisal note + recommendation")
    @PostMapping("/appraisal")
    @PreAuthorize("hasAuthority('LOS_UW:APPRAISE')")
    ApiResponse<UnderwritingViews.Summary> appraise(@PathVariable Long id, @Valid @RequestBody AppraisalRequest r) {
        var user = CurrentUser.required();
        uw.appraise(id, r.recommendation(), r.recommendedAmount(), r.recommendedTenure(), r.notes(), user);
        return ApiResponse.ok(uw.summary(id, user));
    }

    @Operation(summary = "Submit: -> DEVIATION_APPROVAL or PENDING_SANCTION")
    @PostMapping("/underwriting/submit")
    @PreAuthorize("hasAuthority('LOS_UW:SUBMIT')")
    ApiResponse<StatusResponse> submit(@PathVariable Long id) {
        var user = CurrentUser.required();
        String status = uw.submit(id, user);
        return ApiResponse.ok(new StatusResponse(status, uw.summary(id, user)));
    }

    @Operation(summary = "Approve / reject a deviation within delegation")
    @PostMapping("/deviations/{devId}/decision")
    @PreAuthorize("hasAuthority('LOS_DEVIATION:DECIDE')")
    ApiResponse<StatusResponse> decide(@PathVariable Long id, @PathVariable Long devId,
            @Valid @RequestBody DecisionRequest r) {
        var user = CurrentUser.required();
        String status = uw.decideDeviation(id, devId, "APPROVE".equals(r.decision()), r.remarks(), user);
        return ApiResponse.ok(new StatusResponse(status, uw.summary(id, user)));
    }
}
