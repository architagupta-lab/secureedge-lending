package in.secureedge.lending.lms.recompute.controller;

import in.secureedge.lending.lms.recompute.api.RecomputeApi.Result;
import in.secureedge.lending.lms.recompute.service.BackdatedRecomputeService;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Manual backdated recompute of a loan (task 35); receipts and reversals trigger it automatically. */
@Tag(name = "LMS - Backdated recompute")
@RestController
@RequestMapping("/api/v1/lms/loan-accounts/{id}/recompute")
@RequiredArgsConstructor
class RecomputeController {

    private final BackdatedRecomputeService service;

    record RecomputeRequest(@NotNull LocalDate fromDate, @NotBlank @Size(min = 5, max = 300) String reason) {
    }

    @Operation(summary = "Recompute DPD history, accrual, late-payment charges and classification from a past date")
    @PostMapping
    @PreAuthorize("hasAuthority('LMS_RECOMPUTE:RUN')")
    ApiResponse<Result> run(@PathVariable Long id, @Valid @RequestBody RecomputeRequest r) {
        var user = CurrentUser.required();
        service.requireAccess(id, user);
        Result res = service.recompute(id, r.fromDate(), "MANUAL", null, r.reason(), user.userId());
        if ("NOT_BACKDATED".equals(res.status())) {
            throw new BusinessException("RCM-101", "fromDate must be before the business date");
        }
        return ApiResponse.ok(res);
    }

    @Operation(summary = "Recompute runs of a loan, newest first")
    @GetMapping
    @PreAuthorize("hasAuthority('LMS_RECOMPUTE:VIEW')")
    ApiResponse<List<Map<String, Object>>> list(@PathVariable Long id) {
        return ApiResponse.ok(service.runs(id, CurrentUser.required()));
    }
}
