package in.secureedge.lending.lms.closure.controller;

import in.secureedge.lending.lms.closure.service.ClosureService;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.document.api.DocumentApi;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Closure, NOC (Blueprint 9.3 GET /loan-accounts/{id}/noc), document release. */
@Tag(name = "LMS - Closure")
@RestController
@RequestMapping("/api/v1/lms/loan-accounts/{id}")
@RequiredArgsConstructor
class ClosureController {

    private final ClosureService closure;
    private final DocumentApi documents;
    private final in.secureedge.lending.lms.closure.service.RefundService refunds;

    record ReleaseRequest(@NotBlank @Size(min = 5, max = 300) String remarks) {
    }

    @GetMapping("/closure")
    @PreAuthorize("hasAuthority('LMS_LOAN:VIEW')")
    ApiResponse<Map<String, Object>> summary(@PathVariable Long id) {
        return ApiResponse.ok(closure.summary(id));
    }

    @Operation(summary = "Download the NOC")
    @GetMapping("/noc")
    @PreAuthorize("hasAuthority('LMS_LOAN:VIEW')")
    ResponseEntity<byte[]> noc(@PathVariable Long id) {
        Long docId = closure.nocDocumentId(id);
        if (docId == null) {
            throw new NotFoundException("CLS-404", "Loan is not closed");
        }
        var c = documents.open(docId);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(c.fileName()).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(c.content());
    }

    @Operation(summary = "Refund excess held on a closed loan (CBS payout via outbox; Idempotency-Key)")
    @PostMapping("/refunds")
    @PreAuthorize("hasAuthority('LMS_REFUND:CREATE')")
    ApiResponse<Map<String, Object>> refund(@PathVariable Long id,
            @org.springframework.web.bind.annotation.RequestHeader(value = "Idempotency-Key", required = false) String key) {
        if (key == null || key.isBlank()) {
            throw new in.secureedge.lending.platform.common.exception.BusinessException("RFD-100", "Idempotency-Key header required");
        }
        return ApiResponse.ok(refunds.request(id, key, CurrentUser.required()));
    }

    @GetMapping("/refunds")
    @PreAuthorize("hasAuthority('LMS_LOAN:VIEW')")
    ApiResponse<java.util.List<Map<String, Object>>> refunds(@PathVariable Long id) {
        return ApiResponse.ok(refunds.list(id));
    }

    @Operation(summary = "Record that original documents were handed back and charges removed")
    @PostMapping("/closure/documents-released")
    @PreAuthorize("hasAuthority('LMS_CLOSURE:DOCS')")
    ApiResponse<Map<String, Object>> released(@PathVariable Long id, @Valid @RequestBody ReleaseRequest r) {
        closure.documentsReleased(id, r.remarks(), CurrentUser.required());
        return ApiResponse.ok(closure.summary(id));
    }
}
