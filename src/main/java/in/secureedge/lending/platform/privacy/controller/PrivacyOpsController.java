package in.secureedge.lending.platform.privacy.controller;

import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.document.api.DocumentApi.DocumentContent;
import in.secureedge.lending.platform.privacy.dto.PrivacyViews.Breach;
import in.secureedge.lending.platform.privacy.dto.PrivacyViews.LogTable;
import in.secureedge.lending.platform.privacy.dto.PrivacyViews.RetentionView;
import in.secureedge.lending.platform.privacy.service.BreachService;
import in.secureedge.lending.platform.privacy.service.BreachService.NewBreach;
import in.secureedge.lending.platform.privacy.service.RetentionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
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

/** DPDP part 2: retention / erasure, personal data breach register, log retention (see docs/DPDP.md). */
@Tag(name = "Privacy (DPDP)")
@RestController
@RequiredArgsConstructor
class PrivacyOpsController {

    private final RetentionService retention;
    private final BreachService breaches;

    record BreachRequest(@NotBlank @Size(max = 200) String title, @NotBlank @Size(max = 4000) String description,
            @NotBlank String nature, @NotBlank @Size(max = 500) String dataCategories, @Size(max = 300) String location,
            Instant occurredFrom, Instant occurredTo, Instant discoveredAt, @PositiveOrZero Integer estimatedAffected,
            @Size(max = 2000) String likelyImpact, @Size(max = 4000) String mitigation, @NotBlank @Size(max = 300) String contactPerson) {
    }

    record BreachUpdate(@Size(max = 2000) String likelyImpact, @Size(max = 4000) String mitigation,
            @PositiveOrZero Integer estimatedAffected) {
    }

    record Affected(@NotEmpty @Size(max = 10000) List<Long> customerIds) {
    }

    record Reference(@NotBlank @Size(max = 100) String reference) {
    }

    record Notes(@NotBlank @Size(min = 10, max = 2000) String notes) {
    }

    // ------------------------------------------------------------------ retention

    @Operation(summary = "Until when each module must keep the customer's data, and whether it can be erased now")
    @GetMapping("/api/v1/customers/{id}/privacy/retention")
    @PreAuthorize("hasAuthority('PRIVACY:VIEW')")
    ApiResponse<RetentionView> retention(@PathVariable Long id) {
        return ApiResponse.ok(retention.view(id));
    }

    @Operation(summary = "Run the retention job now (erases customers whose retention is over)")
    @PostMapping("/api/v1/admin/privacy/retention/run")
    @PreAuthorize("hasAuthority('PRIVACY:ERASE')")
    ApiResponse<Map<String, Integer>> run() {
        return ApiResponse.ok(Map.of("erased", retention.run()));
    }

    @Operation(summary = "Log tables: rows, oldest entry, rows older than a year (kept at least one year)")
    @GetMapping("/api/v1/privacy/log-retention")
    @PreAuthorize("hasAuthority('PRIVACY:VIEW')")
    ApiResponse<List<LogTable>> logs() {
        return ApiResponse.ok(retention.logs());
    }

    // ------------------------------------------------------------------ breaches

    @Operation(summary = "Record a personal data breach (ops alerted; Board report due in 72 hours)")
    @PostMapping("/api/v1/privacy/breaches")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PRIVACY:BREACH')")
    ApiResponse<Breach> record(@Valid @RequestBody BreachRequest r) {
        return ApiResponse.ok(breaches.record(new NewBreach(r.title(), r.description(), r.nature(), r.dataCategories(),
                r.location(), r.occurredFrom(), r.occurredTo(), r.discoveredAt(), r.estimatedAffected(), r.likelyImpact(),
                r.mitigation(), r.contactPerson()), CurrentUser.required()));
    }

    @GetMapping("/api/v1/privacy/breaches")
    @PreAuthorize("hasAuthority('PRIVACY:BREACH')")
    ApiResponse<List<Breach>> list(@RequestParam(defaultValue = "true") boolean open) {
        return ApiResponse.ok(breaches.list(open));
    }

    @GetMapping("/api/v1/privacy/breaches/{id}")
    @PreAuthorize("hasAuthority('PRIVACY:BREACH')")
    ApiResponse<Breach> get(@PathVariable Long id) {
        return ApiResponse.ok(breaches.get(id));
    }

    @Operation(summary = "Update the likely impact, measures and estimated number affected")
    @PostMapping("/api/v1/privacy/breaches/{id}/update")
    @PreAuthorize("hasAuthority('PRIVACY:BREACH')")
    ApiResponse<Breach> update(@PathVariable Long id, @Valid @RequestBody BreachUpdate r) {
        return ApiResponse.ok(breaches.update(id, r.likelyImpact(), r.mitigation(), r.estimatedAffected(), CurrentUser.required()));
    }

    @Operation(summary = "Add affected customers")
    @PostMapping("/api/v1/privacy/breaches/{id}/affected")
    @PreAuthorize("hasAuthority('PRIVACY:BREACH')")
    ApiResponse<Breach> affected(@PathVariable Long id, @Valid @RequestBody Affected r) {
        return ApiResponse.ok(breaches.addAffected(id, r.customerIds(), CurrentUser.required()));
    }

    @Operation(summary = "Tell affected customers (e-mail; the rest counted for a letter / call)")
    @PostMapping("/api/v1/privacy/breaches/{id}/notify-customers")
    @PreAuthorize("hasAuthority('PRIVACY:BREACH')")
    ApiResponse<Breach> notifyCustomers(@PathVariable Long id) {
        return ApiResponse.ok(breaches.notifyCustomers(id, CurrentUser.required()));
    }

    @Operation(summary = "Record the first intimation to the Data Protection Board (reference)")
    @PostMapping("/api/v1/privacy/breaches/{id}/board-intimation")
    @PreAuthorize("hasAuthority('PRIVACY:BREACH')")
    ApiResponse<Breach> intimate(@PathVariable Long id, @Valid @RequestBody Reference r) {
        return ApiResponse.ok(breaches.intimateBoard(id, r.reference(), CurrentUser.required()));
    }

    @Operation(summary = "Prepare the detailed Board report (PDF) and record its submission reference")
    @PostMapping("/api/v1/privacy/breaches/{id}/board-report")
    @PreAuthorize("hasAuthority('PRIVACY:BREACH')")
    ApiResponse<Breach> report(@PathVariable Long id, @Valid @RequestBody Reference r) {
        return ApiResponse.ok(breaches.reportToBoard(id, r.reference(), CurrentUser.required()));
    }

    @GetMapping("/api/v1/privacy/breaches/{id}/board-report")
    @PreAuthorize("hasAuthority('PRIVACY:BREACH')")
    ResponseEntity<byte[]> download(@PathVariable Long id) {
        DocumentContent c = breaches.report(id);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(c.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(c.fileName()).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(c.content());
    }

    @Operation(summary = "Close a reported breach (not by the officer who recorded it)")
    @PostMapping("/api/v1/privacy/breaches/{id}/close")
    @PreAuthorize("hasAuthority('PRIVACY:BREACH')")
    ApiResponse<Breach> close(@PathVariable Long id, @Valid @RequestBody Notes r) {
        return ApiResponse.ok(breaches.close(id, r.notes(), CurrentUser.required()));
    }
}
