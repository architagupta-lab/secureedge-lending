package in.secureedge.lending.los.predisbursal.controller;

import in.secureedge.lending.los.predisbursal.service.PreDisbursalService;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Stage 8 APIs (Blueprint 9.2: /conditions/{cid}/clear, /ready-for-disbursal). */
@Tag(name = "LOS - Pre-disbursal")
@RestController
@RequestMapping("/api/v1/los/applications/{id}")
@RequiredArgsConstructor
class PreDisbursalController {

    private final PreDisbursalService service;

    record ClearRequest(@NotBlank @Size(min = 5, max = 500) String remarks) {
    }

    @Operation(summary = "Pre-disbursal checklist")
    @GetMapping("/pre-disbursal")
    @PreAuthorize("hasAuthority('LOS_APPLICATION:VIEW') or hasAuthority('LOS_APPLICATION:VIEW_BRANCH')")
    ApiResponse<PreDisbursalService.Summary> summary(@PathVariable Long id) {
        return ApiResponse.ok(service.summary(id, CurrentUser.required()));
    }

    @Operation(summary = "Clear a pre-disbursal condition")
    @PostMapping("/conditions/{cid}/clear")
    @PreAuthorize("hasAuthority('LOS_PREDISB:CLEAR')")
    ApiResponse<PreDisbursalService.Summary> clear(@PathVariable Long id, @PathVariable Long cid,
            @Valid @RequestBody ClearRequest r) {
        var user = CurrentUser.required();
        service.clearCondition(id, cid, r.remarks(), user);
        return ApiResponse.ok(service.summary(id, user));
    }

    @Operation(summary = "Ops final check -> READY_FOR_DISBURSAL (LMS handoff event)")
    @PostMapping("/ready-for-disbursal")
    @PreAuthorize("hasAuthority('LOS_PREDISB:READY')")
    ApiResponse<PreDisbursalService.Summary> ready(@PathVariable Long id) {
        var user = CurrentUser.required();
        service.markReady(id, user);
        return ApiResponse.ok(service.summary(id, user));
    }
}
