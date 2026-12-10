package in.secureedge.lending.los.kyc.controller;

import in.secureedge.lending.los.kyc.dto.KycViews;
import in.secureedge.lending.los.kyc.service.AadhaarKycService;
import in.secureedge.lending.los.kyc.service.AadhaarKycService.OtpRequested;
import in.secureedge.lending.los.kyc.service.AadhaarKycService.OtpVerified;
import in.secureedge.lending.los.kyc.service.KycService;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Aadhaar OTP eKYC (task 39): POST .../kyc/aadhaar-otp/request, then .../kyc/aadhaar-otp/verify. */
@Tag(name = "LOS - KYC")
@RestController
@RequestMapping("/api/v1/los/applications/{id}/kyc/aadhaar-otp")
@RequiredArgsConstructor
class AadhaarOtpController {

    private final AadhaarKycService aadhaar;
    private final KycService kyc;

    /** The Aadhaar number is a secret of the request: never printed. */
    record OtpRequestBody(@NotNull Long applicantId,
            @NotNull @Pattern(regexp = "^[0-9]{12}$", message = "Aadhaar number must be 12 digits") String aadhaarNumber,
            boolean consent) {

        @Override
        public String toString() {
            return "OtpRequestBody[applicantId=" + applicantId + "]";
        }
    }

    record OtpVerifyBody(@NotNull Long otpRequestId, @NotNull @Pattern(regexp = "^[0-9]{6}$", message = "OTP must be 6 digits") String otp) {

        @Override
        public String toString() {
            return "OtpVerifyBody[otpRequestId=" + otpRequestId + "]";
        }
    }

    record VerifyResponse(OtpVerified result, KycViews.Summary summary) {
    }

    @Operation(summary = "Send an OTP to the applicant's Aadhaar-linked mobile (needs customer consent)")
    @PostMapping("/request")
    @PreAuthorize("hasAuthority('LOS_KYC:RUN')")
    ApiResponse<OtpRequested> request(@PathVariable Long id, @Valid @RequestBody OtpRequestBody body) {
        return ApiResponse.ok(aadhaar.requestOtp(id, body.applicantId(), body.aadhaarNumber(), body.consent(), CurrentUser.required()));
    }

    @Operation(summary = "Verify the Aadhaar OTP; keeps only the vendor reference token")
    @PostMapping("/verify")
    @PreAuthorize("hasAuthority('LOS_KYC:RUN')")
    ApiResponse<VerifyResponse> verify(@PathVariable Long id, @Valid @RequestBody OtpVerifyBody body) {
        var user = CurrentUser.required();
        OtpVerified r = aadhaar.verifyOtp(id, body.otpRequestId(), body.otp(), user);
        return ApiResponse.ok(new VerifyResponse(r, kyc.summary(id, user)));
    }
}
