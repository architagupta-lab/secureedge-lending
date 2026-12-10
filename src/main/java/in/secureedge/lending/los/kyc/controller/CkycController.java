package in.secureedge.lending.los.kyc.controller;

import in.secureedge.lending.los.kyc.dto.KycViews;
import in.secureedge.lending.los.kyc.service.CkycService;
import in.secureedge.lending.los.kyc.service.CkycService.CkycView;
import in.secureedge.lending.los.kyc.service.CkycService.Downloaded;
import in.secureedge.lending.los.kyc.service.CkycService.OtpRequested;
import in.secureedge.lending.los.kyc.service.KycService;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.customer.api.AddressDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * CKYC (task 40). Search = POST .../kyc/CKYC (also automatic on submission). Download = .../kyc/ckyc/download/request
 * (customer consent, OTP from the registry) then .../kyc/ckyc/download/verify. The record can then fill the address.
 */
@Tag(name = "LOS - KYC")
@RestController
@RequestMapping("/api/v1/los/applications/{id}/kyc/ckyc")
@RequiredArgsConstructor
class CkycController {

    private final CkycService ckyc;
    private final KycService kyc;

    record DownloadRequest(@NotNull Long applicantId, boolean consent) {
    }

    record DownloadVerify(@NotNull Long recordId,
            @NotNull @Pattern(regexp = "^[0-9]{6}$", message = "OTP must be 6 digits") String otp) {

        @Override
        public String toString() {
            return "DownloadVerify[recordId=" + recordId + "]";
        }
    }

    record UseAddress(@NotBlank @Pattern(regexp = "PERMANENT|CURRENT", message = "PERMANENT or CURRENT") String type) {
    }

    record DownloadResponse(Downloaded result, KycViews.Summary summary) {
    }

    @Operation(summary = "CKYC records found for the application's applicants")
    @GetMapping
    @PreAuthorize("hasAuthority('LOS_APPLICATION:VIEW') or hasAuthority('LOS_APPLICATION:VIEW_BRANCH')")
    ApiResponse<List<CkycView>> list(@PathVariable Long id) {
        return ApiResponse.ok(ckyc.list(id, CurrentUser.required()));
    }

    @Operation(summary = "One CKYC record (downloaded details included once downloaded)")
    @GetMapping("/{recordId}")
    @PreAuthorize("hasAuthority('LOS_APPLICATION:VIEW') or hasAuthority('LOS_APPLICATION:VIEW_BRANCH')")
    ApiResponse<CkycView> get(@PathVariable Long id, @PathVariable Long recordId) {
        return ApiResponse.ok(ckyc.get(id, recordId, CurrentUser.required()));
    }

    @Operation(summary = "Start the CKYC download: the registry sends an OTP to the customer (needs consent)")
    @PostMapping("/download/request")
    @PreAuthorize("hasAuthority('LOS_KYC:RUN')")
    ApiResponse<OtpRequested> request(@PathVariable Long id, @Valid @RequestBody DownloadRequest body) {
        return ApiResponse.ok(ckyc.requestDownload(id, body.applicantId(), body.consent(), CurrentUser.required()));
    }

    @Operation(summary = "Enter the customer's OTP: downloads the record and links the CKYC number to the customer")
    @PostMapping("/download/verify")
    @PreAuthorize("hasAuthority('LOS_KYC:RUN')")
    ApiResponse<DownloadResponse> verify(@PathVariable Long id, @Valid @RequestBody DownloadVerify body) {
        var user = CurrentUser.required();
        Downloaded r = ckyc.download(id, body.recordId(), body.otp(), user);
        return ApiResponse.ok(new DownloadResponse(r, kyc.summary(id, user)));
    }

    @Operation(summary = "Copy the downloaded CKYC address to the customer (PERMANENT or CURRENT)")
    @PostMapping("/{recordId}/use-address")
    @PreAuthorize("hasAuthority('LOS_KYC:RUN')")
    ApiResponse<AddressDto> useAddress(@PathVariable Long id, @PathVariable Long recordId, @Valid @RequestBody UseAddress body) {
        return ApiResponse.ok(ckyc.useAddress(id, recordId, body.type(), CurrentUser.required()));
    }
}
