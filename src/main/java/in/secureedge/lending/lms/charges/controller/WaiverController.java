package in.secureedge.lending.lms.charges.controller;

import in.secureedge.lending.lms.charges.service.WaiverService;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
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

/** Blueprint 9.3: GET /charges, POST /waivers, GET /waivers, POST /waivers/{wid}/decision. */
@Tag(name = "LMS - Charges and waivers")
@RestController
@RequestMapping("/api/v1/lms/loan-accounts/{id}")
@RequiredArgsConstructor
class WaiverController {

    private final WaiverService service;

    /** @param amount optional - omitted = waive the whole outstanding of the charge */
    record WaiverRequest(@NotNull Long chargeId, @DecimalMin("0.01") BigDecimal amount,
            @NotBlank @Size(min = 10, max = 500) String reason) {
    }

    record WaiverDecision(@NotBlank @Pattern(regexp = "APPROVE|REJECT") String action, @Size(max = 500) String remarks) {
    }

    @Operation(summary = "Charges levied on the loan, with paid, waived and outstanding")
    @GetMapping("/charges")
    @PreAuthorize("hasAuthority('LMS_LOAN:VIEW')")
    ApiResponse<List<Map<String, Object>>> charges(@PathVariable Long id) {
        return ApiResponse.ok(service.charges(id, CurrentUser.required()));
    }

    @Operation(summary = "Request a charge waiver (maker)")
    @PostMapping("/waivers")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('LMS_WAIVER:REQUEST')")
    ApiResponse<Map<String, Object>> request(@PathVariable Long id, @Valid @RequestBody WaiverRequest r) {
        return ApiResponse.ok(service.request(id, r.chargeId(), r.amount(), r.reason(), CurrentUser.required()));
    }

    @Operation(summary = "Waiver requests on the loan, newest first")
    @GetMapping("/waivers")
    @PreAuthorize("hasAuthority('LMS_LOAN:VIEW')")
    ApiResponse<List<Map<String, Object>>> list(@PathVariable Long id) {
        return ApiResponse.ok(service.waivers(id, CurrentUser.required()));
    }

    @Operation(summary = "Approve or reject a waiver (checker, not the requester)")
    @PostMapping("/waivers/{wid}/decision")
    @PreAuthorize("hasAuthority('LMS_WAIVER:APPROVE')")
    ApiResponse<Map<String, Object>> decide(@PathVariable Long id, @PathVariable Long wid,
            @Valid @RequestBody WaiverDecision d) {
        return ApiResponse.ok(service.decide(id, wid, d.action(), d.remarks(), CurrentUser.required()));
    }
}
