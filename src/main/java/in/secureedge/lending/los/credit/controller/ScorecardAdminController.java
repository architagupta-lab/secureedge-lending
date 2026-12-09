package in.secureedge.lending.los.credit.controller;

import in.secureedge.lending.los.credit.dto.ScorecardSpec;
import in.secureedge.lending.los.credit.repository.ScorecardAdminJdbcRepository.Header;
import in.secureedge.lending.los.credit.service.ScorecardAdminService;
import in.secureedge.lending.los.credit.service.ScorecardAdminService.ScorecardDetail;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.workflow.api.ConfigChangeDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Scorecards (Blueprint 9.1, 10.7): /api/v1/admin/scorecards. Versions are immutable: POST adds a new version, DELETE deactivates
 * one. Writes are maker-checker: they return 202 with a PENDING change request that another admin approves under
 * /api/v1/admin/config-changes.
 */
@RestController
@RequestMapping("/api/v1/admin/scorecards")
@RequiredArgsConstructor
class ScorecardAdminController {

    private final ScorecardAdminService scorecards;

    record NewVersionRequest(@NotNull ScorecardSpec scorecard, @NotBlank @Size(min = 5, max = 300) String reason) {
    }

    @GetMapping
    @PreAuthorize("hasAuthority('ADMIN_POLICY:VIEW')")
    ApiResponse<List<Header>> list() {
        return ApiResponse.ok(scorecards.list());
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('ADMIN_POLICY:VIEW')")
    ApiResponse<ScorecardDetail> get(@PathVariable Long id) {
        return ApiResponse.ok(scorecards.get(id));
    }

    /** Adds a new version of the scorecard (its version number is assigned when approved). */
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('ADMIN_POLICY:UPDATE')")
    ApiResponse<ConfigChangeDto> newVersion(@Valid @RequestBody NewVersionRequest r) {
        return ApiResponse.ok(scorecards.requestNewVersion(r.scorecard(), r.reason(), CurrentUser.required()));
    }

    /** Deactivates this version (it is never deleted). */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('ADMIN_POLICY:UPDATE')")
    ApiResponse<ConfigChangeDto> deactivate(@PathVariable Long id, @RequestParam String reason) {
        return ApiResponse.ok(scorecards.requestDeactivate(id, reason, CurrentUser.required()));
    }
}
