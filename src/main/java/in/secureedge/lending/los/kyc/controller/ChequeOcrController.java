package in.secureedge.lending.los.kyc.controller;

import in.secureedge.lending.los.kyc.dto.KycViews;
import in.secureedge.lending.los.kyc.service.KycService;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Cheque OCR (task 41): upload a cheque image, the account number / IFSC / holder name are read and checked. */
@Tag(name = "LOS - KYC")
@RestController
@RequestMapping("/api/v1/los/applications/{id}/kyc")
@RequiredArgsConstructor
class ChequeOcrController {

    private final KycService kyc;

    @Operation(summary = "Read a cheque photo (JPEG / PNG / WEBP, max 5 MB) with Verify Edge; the image is not stored")
    @PostMapping(path = "/cheque-ocr", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('LOS_KYC:RUN')")
    ApiResponse<KycViews.Summary> chequeOcr(@PathVariable Long id, @RequestParam Long applicantId,
            @RequestParam("file") MultipartFile file) throws IOException {
        var user = CurrentUser.required();
        kyc.runChequeOcr(id, applicantId, file.getBytes(), user);
        return ApiResponse.ok(kyc.summary(id, user));
    }
}
