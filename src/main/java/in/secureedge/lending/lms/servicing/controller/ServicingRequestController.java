package in.secureedge.lending.lms.servicing.controller;

import in.secureedge.lending.lms.servicing.service.DueDateChangeService;
import in.secureedge.lending.lms.servicing.service.RoiResetService;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Blueprint 5.1.6 / 9.3: EMI due-date change (maker-checker) and floating-rate ROI reset. */
@Tag(name = "LMS - Servicing")
@RestController
@RequiredArgsConstructor
class ServicingRequestController {

    private static final String LOAN = "/api/v1/lms/loan-accounts/{id}";
    private static final String OPTION = "CHANGE_EMI|CHANGE_TENURE";

    private final DueDateChangeService dueDates;
    private final RoiResetService roiResets;

    record DueDateChangeRequest(@NotNull @Min(1) @Max(28) Integer newEmiDay, @NotBlank @Size(min = 10, max = 500) String reason) {
    }

    record Decision(@NotBlank @Pattern(regexp = "APPROVE|REJECT") String action, @Size(max = 500) String remarks) {
    }

    record RoiResetRequest(@Pattern(regexp = OPTION) String option) {
        String optionOrDefault() {
            return option == null ? "CHANGE_EMI" : option;
        }
    }

    record RoiResetRun(@NotBlank @Pattern(regexp = "[A-Z0-9_]{2,30}") String benchmark, @Pattern(regexp = OPTION) String option) {
    }

    // ------------------------------------------------------------------ due-date change

    @Operation(summary = "Request an EMI due-date change (maker) - returns the preview")
    @PostMapping(LOAN + "/due-date-change-requests")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('LMS_DUE_DATE:REQUEST')")
    ApiResponse<Map<String, Object>> requestDueDate(@PathVariable Long id, @Valid @RequestBody DueDateChangeRequest r) {
        return ApiResponse.ok(dueDates.request(id, r.newEmiDay(), r.reason(), CurrentUser.required()));
    }

    @GetMapping(LOAN + "/due-date-change-requests")
    @PreAuthorize("hasAuthority('LMS_LOAN:VIEW')")
    ApiResponse<List<Map<String, Object>>> dueDateRequests(@PathVariable Long id) {
        return ApiResponse.ok(dueDates.list(id, CurrentUser.required()));
    }

    @Operation(summary = "Approve or reject a due-date change (checker, not the requester)")
    @PostMapping(LOAN + "/due-date-change-requests/{rid}/decision")
    @PreAuthorize("hasAuthority('LMS_DUE_DATE:APPROVE')")
    ApiResponse<Map<String, Object>> decideDueDate(@PathVariable Long id, @PathVariable Long rid, @Valid @RequestBody Decision d) {
        return ApiResponse.ok(dueDates.decide(id, rid, d.action(), d.remarks(), CurrentUser.required()));
    }

    // ------------------------------------------------------------------ ROI reset

    @Operation(summary = "Preview the ROI reset of a floating-rate loan (changes nothing)")
    @GetMapping(LOAN + "/roi-reset/preview")
    @PreAuthorize("hasAuthority('LMS_LOAN:VIEW')")
    ApiResponse<Map<String, Object>> previewReset(@PathVariable Long id,
            @RequestParam(defaultValue = "CHANGE_EMI") @Pattern(regexp = OPTION) String option) {
        return ApiResponse.ok(roiResets.preview(id, option, CurrentUser.required()));
    }

    @Operation(summary = "Apply the ROI reset to one floating-rate loan")
    @PostMapping(LOAN + "/roi-reset")
    @PreAuthorize("hasAuthority('LMS_ROI_RESET:APPLY')")
    ApiResponse<Map<String, Object>> applyReset(@PathVariable Long id, @Valid @RequestBody(required = false) RoiResetRequest r) {
        String option = r == null ? "CHANGE_EMI" : r.optionOrDefault();
        return ApiResponse.ok(roiResets.apply(id, option, CurrentUser.required()));
    }

    @Operation(summary = "Apply the ROI reset to every floating-rate loan on a benchmark (in your branch scope)")
    @PostMapping("/api/v1/lms/roi-resets/run")
    @PreAuthorize("hasAuthority('LMS_ROI_RESET:APPLY')")
    ApiResponse<Map<String, Object>> run(@Valid @RequestBody RoiResetRun r) {
        return ApiResponse.ok(roiResets.run(r.benchmark(), r.option() == null ? "CHANGE_EMI" : r.option(), CurrentUser.required()));
    }
}
