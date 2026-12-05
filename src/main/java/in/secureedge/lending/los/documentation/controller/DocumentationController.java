package in.secureedge.lending.los.documentation.controller;

import in.secureedge.lending.los.documentation.service.DocumentationService;
import in.secureedge.lending.los.documentation.dto.DocumentationViews;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.integration.api.EsignPort;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Stage 7 APIs (Blueprint 9.2: /kfs, /kfs/accept, /esign/initiate, /esign/callback, /mandate). */
@Tag(name = "LOS - Documentation")
@RestController
@RequiredArgsConstructor
class DocumentationController {

    private static final String BASE = "/api/v1/los/applications/{id}";
    private final DocumentationService docs;

    record AcceptRequest(@NotBlank @Pattern(regexp = "^[0-9]{6}$", message = "6-digit OTP") String otp) {
    }

    record MandateRequest(@NotBlank @Pattern(regexp = "ENACH|UPI_AUTOPAY") String type,
            @DecimalMin("1.00") BigDecimal maxAmount) {
    }

    @Operation(summary = "Sanction letter / KFS / agreement status, eSign and mandate")
    @GetMapping(BASE + "/kfs")
    @PreAuthorize("hasAuthority('LOS_APPLICATION:VIEW') or hasAuthority('LOS_APPLICATION:VIEW_BRANCH')")
    ApiResponse<DocumentationViews.Summary> kfs(@PathVariable Long id) {
        return ApiResponse.ok(docs.summary(id, CurrentUser.required()));
    }

    @Operation(summary = "Record that the KFS was shown to the customer (required before acceptance)")
    @PostMapping(BASE + "/kfs/shown")
    @PreAuthorize("hasAuthority('LOS_KFS:ACCEPT')")
    ApiResponse<DocumentationViews.Summary> shown(@PathVariable Long id) {
        var user = CurrentUser.required();
        docs.markShown(id, user);
        return ApiResponse.ok(docs.summary(id, user));
    }

    @Operation(summary = "Send KFS acceptance OTP to the borrower's mobile")
    @PostMapping(BASE + "/kfs/otp")
    @PreAuthorize("hasAuthority('LOS_KFS:ACCEPT')")
    ApiResponse<Map<String, String>> otp(@PathVariable Long id) {
        docs.sendOtp(id, CurrentUser.required());
        return ApiResponse.ok(Map.of("sent", "true"));
    }

    @Operation(summary = "Customer accepts the KFS with the OTP")
    @PostMapping(BASE + "/kfs/accept")
    @PreAuthorize("hasAuthority('LOS_KFS:ACCEPT')")
    ApiResponse<DocumentationViews.Summary> accept(@PathVariable Long id, @Valid @RequestBody AcceptRequest r) {
        var user = CurrentUser.required();
        docs.accept(id, r.otp(), user);
        return ApiResponse.ok(docs.summary(id, user));
    }

    @Operation(summary = "Re-generate documents for the current sanction (if automatic generation failed)")
    @PostMapping(BASE + "/documentation/generate")
    @PreAuthorize("hasAuthority('LOS_DOCS:GENERATE')")
    ApiResponse<DocumentationViews.Summary> generate(@PathVariable Long id) {
        var user = CurrentUser.required();
        docs.summary(id, user); // visibility check
        docs.generate(id);
        return ApiResponse.ok(docs.summary(id, user));
    }

    @Operation(summary = "Start Aadhaar eSign of the loan agreement")
    @PostMapping(BASE + "/esign/initiate")
    @PreAuthorize("hasAuthority('LOS_ESIGN:INITIATE')")
    ApiResponse<EsignPort.Initiation> initiate(@PathVariable Long id) {
        return ApiResponse.ok(docs.initiateEsign(id, CurrentUser.required()));
    }

    @Operation(summary = "eSign ASP callback (public, HMAC-signed, idempotent)")
    @PostMapping("/api/v1/los/esign/callback")
    ApiResponse<Map<String, String>> callback(@RequestBody String rawBody,
            @RequestHeader(value = "X-Signature", required = false) String signature) {
        return ApiResponse.ok(Map.of("result", docs.esignCallback(rawBody, signature)));
    }

    @Operation(summary = "Register e-NACH / UPI AutoPay mandate on the verified account")
    @PostMapping(BASE + "/mandate")
    @PreAuthorize("hasAuthority('LOS_MANDATE:REGISTER')")
    ApiResponse<DocumentationViews.Summary> mandate(@PathVariable Long id, @Valid @RequestBody MandateRequest r) {
        var user = CurrentUser.required();
        docs.registerMandate(id, r.type(), r.maxAmount(), user);
        return ApiResponse.ok(docs.summary(id, user));
    }
}
