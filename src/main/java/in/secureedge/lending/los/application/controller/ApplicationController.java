package in.secureedge.lending.los.application.controller;

import in.secureedge.lending.los.application.service.ApplicationQueryService;
import in.secureedge.lending.los.application.service.ApplicationQueryService.SearchFilter;
import in.secureedge.lending.los.application.service.ApplicationService;
import in.secureedge.lending.los.application.dto.ApplicationViews.Detail;
import in.secureedge.lending.los.application.dto.ApplicationViews.ListItem;
import in.secureedge.lending.los.application.enums.ApplicationStatus;
import in.secureedge.lending.los.application.dto.AddApplicantRequest;
import in.secureedge.lending.los.application.dto.CancelApplicationRequest;
import in.secureedge.lending.los.application.dto.CreateApplicationRequest;
import in.secureedge.lending.los.application.dto.UpdateApplicationRequest;
import in.secureedge.lending.los.application.dto.CreatedResponse;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.dto.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.format.annotation.DateTimeFormat;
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

/** LOS application capture APIs (Blueprint 9.2). No business logic here. */
@Tag(name = "LOS - Applications")
@RestController
@RequestMapping("/api/v1/los/applications")
@RequiredArgsConstructor
class ApplicationController {

    private final ApplicationService commands;
    private final ApplicationQueryService queries;

    @Operation(summary = "Create a draft application")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('LOS_APPLICATION:CREATE')")
    ApiResponse<CreatedResponse> create(@Valid @RequestBody CreateApplicationRequest request) {
        var user = CurrentUser.required();
        Long id = commands.create(request.toCommand(), user);
        Detail d = queries.get(id, user);
        return ApiResponse.ok(new CreatedResponse(d.id(), d.applicationNo(), d.status()));
    }

    @Operation(summary = "Update a draft (auto-save)")
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('LOS_APPLICATION:UPDATE')")
    ApiResponse<Detail> update(@PathVariable Long id, @Valid @RequestBody UpdateApplicationRequest request) {
        var user = CurrentUser.required();
        commands.updateDraft(id, request.toCommand(), user);
        return ApiResponse.ok(queries.get(id, user));
    }

    @Operation(summary = "Add co-applicant or guarantor")
    @PostMapping("/{id}/applicants")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('LOS_APPLICATION:UPDATE')")
    ApiResponse<Map<String, Long>> addApplicant(@PathVariable Long id, @Valid @RequestBody AddApplicantRequest request) {
        Long applicantId = commands.addApplicant(id, request.toCommand(), CurrentUser.required());
        return ApiResponse.ok(Map.of("applicantId", applicantId));
    }

    @Operation(summary = "Remove co-applicant or guarantor (draft only)")
    @DeleteMapping("/{id}/applicants/{applicantId}")
    @PreAuthorize("hasAuthority('LOS_APPLICATION:UPDATE')")
    ApiResponse<Void> removeApplicant(@PathVariable Long id, @PathVariable Long applicantId) {
        commands.removeApplicant(id, applicantId, CurrentUser.required());
        return ApiResponse.ok(null);
    }

    @Operation(summary = "Submit: DRAFT -> SUBMITTED -> KYC_PENDING")
    @PostMapping("/{id}/submit")
    @PreAuthorize("hasAuthority('LOS_APPLICATION:SUBMIT')")
    ApiResponse<Detail> submit(@PathVariable Long id) {
        var user = CurrentUser.required();
        commands.submit(id, user);
        return ApiResponse.ok(queries.get(id, user));
    }

    @Operation(summary = "Cancel with a reason code")
    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAuthority('LOS_APPLICATION:CANCEL')")
    ApiResponse<Detail> cancel(@PathVariable Long id, @Valid @RequestBody CancelApplicationRequest request) {
        var user = CurrentUser.required();
        commands.cancel(id, request.toCommand(), user);
        return ApiResponse.ok(queries.get(id, user));
    }

    @Operation(summary = "Search / work queue")
    @GetMapping
    @PreAuthorize("hasAuthority('LOS_APPLICATION:VIEW') or hasAuthority('LOS_APPLICATION:VIEW_BRANCH')")
    ApiResponse<PageResponse<ListItem>> search(
            @RequestParam(required = false) Set<ApplicationStatus> status,
            @RequestParam(required = false) Long branchId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        var pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100),
                Sort.by(Sort.Direction.DESC, "id"));
        return ApiResponse.ok(PageResponse.of(
                queries.search(new SearchFilter(status, branchId, from, to, q), CurrentUser.required(), pageable)));
    }

    @Operation(summary = "Application 360 view")
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('LOS_APPLICATION:VIEW') or hasAuthority('LOS_APPLICATION:VIEW_BRANCH')")
    ApiResponse<Detail> get(@PathVariable Long id) {
        return ApiResponse.ok(queries.get(id, CurrentUser.required()));
    }
}
