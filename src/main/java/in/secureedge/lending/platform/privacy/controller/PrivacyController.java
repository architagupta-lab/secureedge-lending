package in.secureedge.lending.platform.privacy.controller;

import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.document.api.DocumentApi.DocumentContent;
import in.secureedge.lending.platform.document.api.DocumentDto;
import in.secureedge.lending.platform.privacy.dto.PrivacyViews.Notice;
import in.secureedge.lending.platform.privacy.dto.PrivacyViews.Request;
import in.secureedge.lending.platform.privacy.service.PrivacyService;
import in.secureedge.lending.platform.privacy.service.PrivacyService.CustomerPrivacy;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** DPDP: privacy notice, consent register, data principal requests (see docs/DPDP.md). */
@Tag(name = "Privacy (DPDP)")
@RestController
@RequiredArgsConstructor
class PrivacyController {

    private final PrivacyService privacy;

    record NoticeRequest(@NotBlank @Size(max = 200) String title, @NotBlank @Size(max = 20000) String body,
            @Size(max = 200) String titleHi, @Size(max = 20000) String bodyHi, LocalDate effectiveFrom) {
    }

    record AckRequest(Integer noticeVersion, String language, @NotBlank String mode, @Size(max = 100) String reference,
            Long applicationId) {
    }

    record ConsentRequest(@NotBlank String purpose, @NotBlank String mode, @Size(max = 100) String reference, Long applicationId) {
    }

    record WithdrawRequest(@NotBlank @Size(max = 300) String reason) {
    }

    record DataRequest(@NotBlank String type, @NotBlank String channel, @NotBlank @Size(min = 5, max = 2000) String details) {
    }

    record Decision(@NotBlank String decision, @NotBlank @Size(max = 2000) String resolution) {
    }

    // ------------------------------------------------------------------ notice

    @Operation(summary = "The privacy notice in effect (en / hi), to show or print for the customer")
    @GetMapping("/api/v1/privacy/notice")
    ApiResponse<Notice> notice(@RequestParam(defaultValue = "en") String language) {
        return ApiResponse.ok(privacy.currentNotice(language));
    }

    @Operation(summary = "Publish a new version of the privacy notice (English, optional Hindi)")
    @PostMapping("/api/v1/admin/privacy/notices")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PRIVACY:NOTICE_ADMIN')")
    ApiResponse<Notice> publish(@Valid @RequestBody NoticeRequest r) {
        return ApiResponse.ok(privacy.publishNotice(r.title(), r.body(), r.titleHi(), r.bodyHi(), r.effectiveFrom(),
                CurrentUser.required()));
    }

    // ------------------------------------------------------------------ customer: notice, consents

    @Operation(summary = "Customer's privacy view: notice acknowledged, consent per purpose, consent history, data requests")
    @GetMapping("/api/v1/customers/{id}/privacy")
    @PreAuthorize("hasAuthority('PRIVACY:VIEW')")
    ApiResponse<CustomerPrivacy> customer(@PathVariable Long id) {
        return ApiResponse.ok(privacy.customer(id));
    }

    @Operation(summary = "Record that the customer was given the privacy notice (before any consent)")
    @PostMapping("/api/v1/customers/{id}/privacy/notice-ack")
    @PreAuthorize("hasAuthority('PRIVACY:CONSENT')")
    ApiResponse<CustomerPrivacy> acknowledge(@PathVariable Long id, @Valid @RequestBody AckRequest r) {
        privacy.acknowledgeNotice(id, r.noticeVersion(), r.language(), r.mode(), r.reference(), r.applicationId(),
                CurrentUser.required());
        return ApiResponse.ok(privacy.customer(id));
    }

    @Operation(summary = "Record a consent for a purpose (KYC_VERIFICATION, BUREAU_PULL, AI_PROCESSING, WHATSAPP, MARKETING)")
    @PostMapping("/api/v1/customers/{id}/consents")
    @PreAuthorize("hasAuthority('PRIVACY:CONSENT')")
    ApiResponse<CustomerPrivacy> consent(@PathVariable Long id, @Valid @RequestBody ConsentRequest r) {
        privacy.giveConsent(id, r.purpose(), r.mode(), r.reference(), r.applicationId(), CurrentUser.required());
        return ApiResponse.ok(privacy.customer(id));
    }

    @Operation(summary = "Withdraw a consent at the customer's request (processing for that purpose stops)")
    @PostMapping("/api/v1/customers/{id}/consents/{consentId}/withdraw")
    @PreAuthorize("hasAuthority('PRIVACY:CONSENT')")
    ApiResponse<CustomerPrivacy> withdraw(@PathVariable Long id, @PathVariable Long consentId,
            @Valid @RequestBody WithdrawRequest r) {
        privacy.withdrawConsent(id, consentId, r.reason(), CurrentUser.required());
        return ApiResponse.ok(privacy.customer(id));
    }

    // ------------------------------------------------------------------ data principal requests

    @Operation(summary = "Log a data request: ACCESS, CORRECTION, ERASURE, GRIEVANCE or NOMINATION (due date set)")
    @PostMapping("/api/v1/customers/{id}/privacy-requests")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PRIVACY:REQUEST')")
    ApiResponse<Request> logRequest(@PathVariable Long id, @Valid @RequestBody DataRequest r) {
        return ApiResponse.ok(privacy.logRequest(id, r.type(), r.channel(), r.details(), CurrentUser.required()));
    }

    @Operation(summary = "Open data requests, oldest due first (overdue=true: only those past their due date)")
    @GetMapping("/api/v1/privacy-requests")
    @PreAuthorize("hasAuthority('PRIVACY:VIEW')")
    ApiResponse<List<Request>> open(@RequestParam(defaultValue = "false") boolean overdue) {
        return ApiResponse.ok(privacy.openRequests(overdue));
    }

    @GetMapping("/api/v1/privacy-requests/{requestId}")
    @PreAuthorize("hasAuthority('PRIVACY:VIEW')")
    ApiResponse<Request> request(@PathVariable Long requestId) {
        return ApiResponse.ok(privacy.request(requestId));
    }

    @Operation(summary = "ACCESS request: prepare the customer's data summary PDF (what is held, shared with whom, consents)")
    @PostMapping("/api/v1/privacy-requests/{requestId}/data-summary")
    @PreAuthorize("hasAuthority('PRIVACY:REQUEST')")
    ApiResponse<Map<String, Object>> summary(@PathVariable Long requestId) {
        DocumentDto d = privacy.dataSummary(requestId, CurrentUser.required());
        return ApiResponse.ok(Map.of("documentId", d.id(), "fileName", d.fileName()));
    }

    @GetMapping("/api/v1/privacy-requests/{requestId}/data-summary")
    @PreAuthorize("hasAuthority('PRIVACY:VIEW')")
    ResponseEntity<byte[]> download(@PathVariable Long requestId) {
        DocumentContent c = privacy.summaryContent(requestId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(c.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(c.fileName()).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(c.content());
    }

    @Operation(summary = "Close a data request (COMPLETED / REJECTED with the reply); not by the officer who logged it")
    @PostMapping("/api/v1/privacy-requests/{requestId}/decision")
    @PreAuthorize("hasAuthority('PRIVACY:DECIDE')")
    ApiResponse<Request> decide(@PathVariable Long requestId, @Valid @RequestBody Decision r) {
        return ApiResponse.ok(privacy.decide(requestId, r.decision(), r.resolution(), CurrentUser.required()));
    }
}
