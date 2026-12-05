package in.secureedge.lending.lms.reporting.controller;

import in.secureedge.lending.lms.reporting.api.ReportDefinition.Table;
import in.secureedge.lending.lms.reporting.service.CustomerDocumentService;
import in.secureedge.lending.lms.reporting.service.ReportService;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Reports (Blueprint 13.2) and customer documents (9.3 /loan-accounts/{id}/documents/{type}). */
@Tag(name = "Reports")
@RestController
@RequiredArgsConstructor
class ReportController {

    private final ReportService reports;
    private final CustomerDocumentService customerDocs;

    @GetMapping("/api/v1/reports")
    @PreAuthorize("isAuthenticated()")
    ApiResponse<List<Map<String, Object>>> catalogue() {
        return ApiResponse.ok(reports.catalogue(CurrentUser.required()));
    }

    @Operation(summary = "Run a report now and return rows (small reports / dashboards)")
    @PostMapping("/api/v1/reports/{code}/preview")
    @PreAuthorize("isAuthenticated()")
    ApiResponse<Table> preview(@PathVariable String code, @RequestBody(required = false) Map<String, String> params) {
        return ApiResponse.ok(reports.run(code, params == null ? Map.of() : params, CurrentUser.required()));
    }

    @Operation(summary = "Request a report file (async: request -> job -> CSV -> download)")
    @PostMapping("/api/v1/reports/{code}/requests")
    @PreAuthorize("isAuthenticated()")
    ApiResponse<Map<String, Object>> request(@PathVariable String code, @RequestBody(required = false) Map<String, String> params) {
        var user = CurrentUser.required();
        Long id = reports.request(code, params == null ? Map.of() : params, user);
        reports.executeAsync(id, user);
        return ApiResponse.ok(Map.of("requestId", id, "status", "QUEUED"));
    }

    @GetMapping("/api/v1/reports/requests")
    @PreAuthorize("isAuthenticated()")
    ApiResponse<List<Map<String, Object>>> myRequests() {
        return ApiResponse.ok(reports.myRequests(CurrentUser.required()));
    }

    @GetMapping("/api/v1/reports/requests/{id}/download")
    @PreAuthorize("isAuthenticated()")
    ResponseEntity<byte[]> download(@PathVariable Long id) {
        var c = reports.download(id, CurrentUser.required());
        return file(c.fileName(), c.contentType(), c.content());
    }

    @Operation(summary = "Customer document PDF: SOA (from, to) or INTEREST_CERTIFICATE (fy, e.g. 2027 = FY 2026-27)")
    @GetMapping("/api/v1/lms/loan-accounts/{id}/documents/{type}")
    @PreAuthorize("hasAuthority('LMS_LOAN:VIEW')")
    ResponseEntity<byte[]> document(@PathVariable Long id, @PathVariable String type,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Integer fy) {
        var c = customerDocs.generate(id, type, from, to, fy, CurrentUser.required());
        return file(c.fileName(), c.contentType(), c.content());
    }

    private static ResponseEntity<byte[]> file(String name, String type, byte[] content) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(type))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString())
                .header("X-Content-Type-Options", "nosniff").header(HttpHeaders.CACHE_CONTROL, "no-store").body(content);
    }
}
