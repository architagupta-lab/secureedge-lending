package in.secureedge.lending.los.kyc.controller;

import in.secureedge.lending.los.kyc.service.KycService;
import in.secureedge.lending.los.kyc.service.KycService.BankDetails;
import in.secureedge.lending.los.kyc.dto.KycViews;
import in.secureedge.lending.los.kyc.enums.CheckType;
import in.secureedge.lending.los.kyc.model.KycVerification;
import in.secureedge.lending.los.kyc.dto.DecisionRequest;
import in.secureedge.lending.los.kyc.dto.RejectRequest;
import in.secureedge.lending.los.kyc.dto.RunCheckRequest;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** KYC APIs (Blueprint 9.2: POST /applications/{id}/kyc/{checkType}). */
@Tag(name = "LOS - KYC")
@RestController
@RequestMapping("/api/v1/los/applications/{id}/kyc")
@RequiredArgsConstructor
class KycController {

    private final KycService kyc;

    record CompleteRequest(@Size(max = 500) String remarks) {
    }

    @Operation(summary = "KYC status per applicant and check")
    @GetMapping
    @PreAuthorize("hasAuthority('LOS_APPLICATION:VIEW') or hasAuthority('LOS_APPLICATION:VIEW_BRANCH')")
    ApiResponse<KycViews.Summary> summary(@PathVariable Long id) {
        return ApiResponse.ok(kyc.summary(id, CurrentUser.required()));
    }

    @Operation(summary = "Run a check: PAN, UPI_NAME, PENNY_DROP or IFSC")
    @PostMapping("/{checkType}")
    @PreAuthorize("hasAuthority('LOS_KYC:RUN')")
    ApiResponse<KycViews.Summary> run(@PathVariable Long id, @PathVariable CheckType checkType,
            @Valid @RequestBody RunCheckRequest req) {
        var user = CurrentUser.required();
        kyc.runCheck(id, req.applicantId(), checkType, new BankDetails(req.accountNumber(), req.ifsc()), user);
        return ApiResponse.ok(kyc.summary(id, user));
    }

    @Operation(summary = "Officer accepts/rejects a result needing review (maker-checker)")
    @PostMapping("/verifications/{verificationId}/decision")
    @PreAuthorize("hasAuthority('LOS_KYC:DECIDE')")
    ApiResponse<KycViews.Summary> decide(@PathVariable Long id, @PathVariable Long verificationId,
            @Valid @RequestBody DecisionRequest req) {
        var user = CurrentUser.required();
        kyc.decide(id, verificationId, KycVerification.Decision.valueOf(req.decision()), req.remarks(), user);
        return ApiResponse.ok(kyc.summary(id, user));
    }

    @Operation(summary = "Complete KYC: KYC_PENDING -> KYC_VERIFIED -> DOCS_PENDING")
    @PostMapping("/complete")
    @PreAuthorize("hasAuthority('LOS_KYC:COMPLETE')")
    ApiResponse<KycViews.Summary> complete(@PathVariable Long id, @Valid @RequestBody(required = false) CompleteRequest req) {
        var user = CurrentUser.required();
        kyc.complete(id, req == null ? null : req.remarks(), user);
        return ApiResponse.ok(kyc.summary(id, user));
    }

    @Operation(summary = "Reject the application at KYC stage (REJECTION reason code)")
    @PostMapping("/reject")
    @PreAuthorize("hasAuthority('LOS_APPLICATION:REJECT')")
    ApiResponse<KycViews.Summary> reject(@PathVariable Long id, @Valid @RequestBody RejectRequest req) {
        var user = CurrentUser.required();
        kyc.reject(id, req.reasonCode(), req.remarks(), user);
        return ApiResponse.ok(kyc.summary(id, user));
    }
}
