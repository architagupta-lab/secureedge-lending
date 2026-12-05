package in.secureedge.lending.lms.loanaccount.controller;

import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.lms.loanaccount.service.LoanQueryService;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.dto.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** LMS loan account APIs (Blueprint 9.3). */
@Tag(name = "LMS - Loan accounts")
@RestController
@RequestMapping("/api/v1/lms/loan-accounts")
@RequiredArgsConstructor
class LoanAccountController {

    private final LoanQueryService loans;

    @Operation(summary = "Search loans (status, branch, DPD range)")
    @GetMapping
    @PreAuthorize("hasAuthority('LMS_LOAN:VIEW')")
    ApiResponse<PageResponse<LoanAccountApi.LoanView>> search(@RequestParam(required = false) String status,
            @RequestParam(required = false) Long branchId, @RequestParam(required = false) Integer dpdFrom,
            @RequestParam(required = false) Integer dpdTo, @RequestParam(required = false) Long applicationId,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(loans.search(status, branchId, dpdFrom, dpdTo, applicationId, CurrentUser.required(), page,
                Math.min(size, 100)));
    }

    @Operation(summary = "Loan 360: terms, balances, DPD, open dues")
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('LMS_LOAN:VIEW')")
    ApiResponse<Map<String, Object>> get(@PathVariable Long id) {
        return ApiResponse.ok(loans.detail(id, CurrentUser.required()));
    }

    @Operation(summary = "Repayment schedule (version optional)")
    @GetMapping("/{id}/schedule")
    @PreAuthorize("hasAuthority('LMS_LOAN:VIEW')")
    ApiResponse<List<Map<String, Object>>> schedule(@PathVariable Long id, @RequestParam(required = false) Integer version) {
        return ApiResponse.ok(loans.schedule(id, version, CurrentUser.required()));
    }

    @Operation(summary = "Statement of account (ledger)")
    @GetMapping("/{id}/ledger")
    @PreAuthorize("hasAuthority('LMS_LOAN:VIEW')")
    ApiResponse<List<Map<String, Object>>> ledger(@PathVariable Long id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.ok(loans.ledger(id, from, to, CurrentUser.required()));
    }
}
