package in.secureedge.lending.platform.workflow.controller;

import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.workflow.api.ConfigChangeDto;
import in.secureedge.lending.platform.workflow.repository.DelegationAdminJdbcRepository.Rule;
import in.secureedge.lending.platform.workflow.service.DelegationAdminService;
import in.secureedge.lending.platform.workflow.service.DelegationAdminService.RuleInput;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Delegation matrix admin (Blueprint 9.1, 10.9): /api/v1/admin/delegation-matrix. Changes are maker-checker: each write returns
 * 202 with a PENDING change request that another admin approves under /api/v1/admin/config-changes.
 */
@RestController
@RequestMapping("/api/v1/admin/delegation-matrix")
@RequiredArgsConstructor
class DelegationAdminController {

    private final DelegationAdminService matrix;

    record RuleRequest(@Size(max = 30) String productCode, @NotBlank @Size(max = 40) String roleCode,
            @NotBlank String branchType, @NotNull BigDecimal maxAmount, @NotNull Integer maxDeviationLevel, @NotNull Integer rank,
            @NotBlank @Size(min = 5, max = 300) String reason) {
        RuleInput toInput() {
            return new RuleInput(productCode, roleCode, branchType, maxAmount, maxDeviationLevel, rank);
        }
    }

    @GetMapping
    @PreAuthorize("hasAuthority('ADMIN_POLICY:VIEW')")
    ApiResponse<List<Rule>> list() {
        return ApiResponse.ok(matrix.list());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('ADMIN_POLICY:UPDATE')")
    ApiResponse<ConfigChangeDto> create(@Valid @RequestBody RuleRequest r) {
        return ApiResponse.ok(matrix.requestCreate(r.toInput(), r.reason(), CurrentUser.required()));
    }

    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('ADMIN_POLICY:UPDATE')")
    ApiResponse<ConfigChangeDto> update(@PathVariable Long id, @Valid @RequestBody RuleRequest r) {
        return ApiResponse.ok(matrix.requestUpdate(id, r.toInput(), r.reason(), CurrentUser.required()));
    }

    /** Deactivates the rule (it is never deleted). */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('ADMIN_POLICY:UPDATE')")
    ApiResponse<ConfigChangeDto> deactivate(@PathVariable Long id, @RequestParam String reason) {
        return ApiResponse.ok(matrix.requestDeactivate(id, reason, CurrentUser.required()));
    }
}
