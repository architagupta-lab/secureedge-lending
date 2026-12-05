package in.secureedge.lending.los.documents.controller;

import in.secureedge.lending.los.documents.service.LosDocumentService;
import in.secureedge.lending.los.documents.dto.LosDocumentViews;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.document.api.DocumentApi.DocumentContent;
import in.secureedge.lending.platform.document.api.DocumentApi.ReviewDecision;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.io.IOException;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Document APIs for an application (Blueprint 9.1 / 9.2). Files are never served from public URLs. */
@Tag(name = "LOS - Documents")
@RestController
@RequestMapping("/api/v1/los/applications/{id}/documents")
@RequiredArgsConstructor
class LosDocumentController {

    private final LosDocumentService service;

    record ReviewRequest(@NotBlank @Pattern(regexp = "VERIFIED|REJECTED") String decision,
            @Size(max = 500) String remarks) {
    }

    record CompleteRequest(@Size(max = 500) String remarks) {
    }

    @Operation(summary = "Checklist with uploaded documents per applicant")
    @GetMapping
    @PreAuthorize("hasAuthority('LOS_APPLICATION:VIEW') or hasAuthority('LOS_APPLICATION:VIEW_BRANCH')")
    ApiResponse<LosDocumentViews.Summary> summary(@PathVariable Long id) {
        return ApiResponse.ok(service.summary(id, CurrentUser.required()));
    }

    @Operation(summary = "Upload a document (multipart: file, applicantId, docType). PDF/JPG/PNG, max 10 MB")
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('LOS_DOC:UPLOAD')")
    ResponseEntity<ApiResponse<LosDocumentViews.Summary>> upload(@PathVariable Long id,
            @RequestParam("file") MultipartFile file, @RequestParam Long applicantId, @RequestParam String docType)
            throws IOException {
        var user = CurrentUser.required();
        service.upload(id, applicantId, docType, file.getOriginalFilename(), file.getBytes(), user);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(service.summary(id, user)));
    }

    @Operation(summary = "Verify or reject a document (not your own upload)")
    @PostMapping("/{docId}/verify")
    @PreAuthorize("hasAuthority('LOS_DOC:VERIFY')")
    ApiResponse<LosDocumentViews.Summary> review(@PathVariable Long id, @PathVariable Long docId,
            @Valid @RequestBody ReviewRequest req) {
        var user = CurrentUser.required();
        ReviewDecision decision = ReviewDecision.valueOf(req.decision());
        if (decision == ReviewDecision.REJECTED && (req.remarks() == null || req.remarks().isBlank())) {
            throw new BusinessException("LDOC-106", "Give a reason when rejecting a document");
        }
        service.review(id, docId, decision, req.remarks(), user);
        return ApiResponse.ok(service.summary(id, user));
    }

    @Operation(summary = "All mandatory documents verified: DOCS_PENDING -> CREDIT_ASSESSMENT")
    @PostMapping("/complete")
    @PreAuthorize("hasAuthority('LOS_DOC:COMPLETE')")
    ApiResponse<LosDocumentViews.Summary> complete(@PathVariable Long id,
            @Valid @RequestBody(required = false) CompleteRequest req) {
        var user = CurrentUser.required();
        service.complete(id, req == null ? null : req.remarks(), user);
        return ApiResponse.ok(service.summary(id, user));
    }

    @Operation(summary = "Download (authenticated, audited, always as attachment)")
    @GetMapping("/{docId}/download")
    @PreAuthorize("hasAuthority('LOS_APPLICATION:VIEW') or hasAuthority('LOS_APPLICATION:VIEW_BRANCH')")
    ResponseEntity<byte[]> download(@PathVariable Long id, @PathVariable Long docId) {
        DocumentContent c = service.download(id, docId, CurrentUser.required());
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(c.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(c.fileName()).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(c.content());
    }
}
