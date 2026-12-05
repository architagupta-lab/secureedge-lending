package in.secureedge.lending.lms.collection.controller;

import in.secureedge.lending.lms.collection.service.LoanCommunicationService;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.communication.api.CommunicationApi.PreferenceChange;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Customer communication on a loan (Blueprint 16.4 / 16.5) and the UPI payment-link webhook. */
@Tag(name = "Loan communication")
@RestController
@RequiredArgsConstructor
class LoanCommunicationController {

    private static final String BASE = "/api/v1/lms/loan-accounts/{id}/communication";

    private final LoanCommunicationService service;

    record PauseRequest(@NotBlank @Pattern(regexp = "DISPUTE|COMPLAINT|HUMAN_REQUESTED|OTHER") String reason,
            @NotBlank @Size(min = 5, max = 500) String remarks, LocalDate until) {
    }

    record ResolveRequest(@NotBlank @Size(min = 5, max = 500) String resolution) {
    }

    @GetMapping(BASE)
    @PreAuthorize("hasAuthority('COMMUNICATION:VIEW')")
    ApiResponse<Map<String, Object>> view(@PathVariable Long id) {
        return ApiResponse.ok(service.view(id, CurrentUser.required()));
    }

    @Operation(summary = "Change the borrower's preferences / consents (WhatsApp opt-in, stop calls, e-mail opt-out, AI consent, language)")
    @PutMapping(BASE + "/preferences")
    @PreAuthorize("hasAuthority('COMMUNICATION:MANAGE')")
    ApiResponse<Map<String, Object>> preferences(@PathVariable Long id, @RequestBody PreferenceChange change) {
        return ApiResponse.ok(service.preferences(id, change, CurrentUser.required()));
    }

    @Operation(summary = "Pause automated reminders / recovery contact (dispute, complaint, customer asked for a person)")
    @PostMapping(BASE + "/pauses")
    @PreAuthorize("hasAuthority('COMMUNICATION:MANAGE')")
    ApiResponse<Map<String, Object>> pause(@PathVariable Long id, @Valid @RequestBody PauseRequest r) {
        return ApiResponse.ok(service.pause(id, r.reason(), r.remarks(), r.until(), CurrentUser.required()));
    }

    @PostMapping(BASE + "/pauses/{pauseId}/resolve")
    @PreAuthorize("hasAuthority('COMMUNICATION:MANAGE')")
    ApiResponse<Map<String, Object>> resolve(@PathVariable Long id, @PathVariable Long pauseId, @Valid @RequestBody ResolveRequest r) {
        service.resume(id, pauseId, r.resolution(), CurrentUser.required());
        return ApiResponse.ok(service.view(id, CurrentUser.required()));
    }

    @Operation(summary = "Payment-aggregator callback for UPI payment links (public, HMAC-signed, idempotent)")
    @PostMapping("/api/v1/integrations/payment-link/callback")
    ApiResponse<Map<String, Object>> paymentLink(@RequestBody String rawBody,
            @RequestHeader(value = "X-Signature", required = false) String signature) {
        return ApiResponse.ok(service.paymentLinkCallback(rawBody, signature));
    }
}
