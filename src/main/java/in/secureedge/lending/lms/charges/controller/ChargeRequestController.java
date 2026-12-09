package in.secureedge.lending.lms.charges.controller;

import in.secureedge.lending.lms.charges.service.DocumentIssueService;
import in.secureedge.lending.lms.charges.service.ManualChargeService;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Task 32: manual charges (maker-checker) and document copies issued to the customer. */
@Tag(name = "LMS - Charges and waivers")
@RestController
@RequestMapping("/api/v1/lms/loan-accounts/{id}")
@RequiredArgsConstructor
class ChargeRequestController {

    private final ManualChargeService manual;
    private final DocumentIssueService documents;

    /** @param baseAmount needed only for a PERCENT charge */
    record ChargeRequest(@NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_]{2,29}") String chargeCode,
            @DecimalMin("0.01") BigDecimal baseAmount, @NotBlank @Size(min = 10, max = 500) String reason) {
    }

    record Decision(@NotBlank @Pattern(regexp = "APPROVE|REJECT") String action, @Size(max = 500) String remarks) {
    }

    record IssueRequest(@NotBlank @Pattern(regexp = "NOC|SOA|INTEREST_CERTIFICATE|REPAYMENT_SCHEDULE") String documentType,
            @Size(max = 300) String remarks) {
    }

    @Operation(summary = "Charges staff can raise by hand on this loan, with their amounts")
    @GetMapping("/charge-requests/available")
    @PreAuthorize("hasAuthority('LMS_CHARGE:REQUEST')")
    ApiResponse<List<Map<String, Object>>> available(@PathVariable Long id) {
        return ApiResponse.ok(manual.available(id, CurrentUser.required()));
    }

    @Operation(summary = "Raise a manual charge (maker) - amount from the product's schedule of charges")
    @PostMapping("/charge-requests")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('LMS_CHARGE:REQUEST')")
    ApiResponse<Map<String, Object>> request(@PathVariable Long id, @Valid @RequestBody ChargeRequest r) {
        return ApiResponse.ok(manual.request(id, r.chargeCode(), r.baseAmount(), r.reason(), CurrentUser.required()));
    }

    @GetMapping("/charge-requests")
    @PreAuthorize("hasAuthority('LMS_LOAN:VIEW')")
    ApiResponse<List<Map<String, Object>>> requests(@PathVariable Long id) {
        return ApiResponse.ok(manual.list(id, CurrentUser.required()));
    }

    @Operation(summary = "Approve (levy) or reject a manual charge (checker, not the maker)")
    @PostMapping("/charge-requests/{rid}/decision")
    @PreAuthorize("hasAuthority('LMS_CHARGE:APPROVE')")
    ApiResponse<Map<String, Object>> decide(@PathVariable Long id, @PathVariable Long rid, @Valid @RequestBody Decision d) {
        return ApiResponse.ok(manual.decide(id, rid, d.action(), d.remarks(), CurrentUser.required()));
    }

    @Operation(summary = "Issue a document copy to the customer - free within the yearly quota, then charged")
    @PostMapping("/document-issues")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('LMS_DOCUMENT:ISSUE')")
    ApiResponse<Map<String, Object>> issue(@PathVariable Long id, @Valid @RequestBody IssueRequest r) {
        return ApiResponse.ok(documents.issue(id, r.documentType(), r.remarks(), CurrentUser.required()));
    }

    @GetMapping("/document-issues")
    @PreAuthorize("hasAuthority('LMS_LOAN:VIEW')")
    ApiResponse<List<Map<String, Object>>> issues(@PathVariable Long id) {
        return ApiResponse.ok(documents.list(id, CurrentUser.required()));
    }
}
