package in.secureedge.lending.platform.batch.controller;

import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.batch.api.EodApi;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import in.secureedge.lending.platform.batch.service.EodRunner;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Operations: run EOD (normally scheduled by the bank's job scheduler) and see recent runs. */
@RestController
@RequestMapping("/api/v1/admin/eod")
@RequiredArgsConstructor
class EodController {

    private final EodApi eod;
    private final BusinessDateService businessDate;
    private final EodRunner runner;

    @PostMapping("/run")
    @PreAuthorize("hasAuthority('BATCH:EOD_RUN')")
    ApiResponse<EodApi.Result> run() {
        return ApiResponse.ok(eod.run(CurrentUser.required().username()));
    }

    record ReopenRequest(@jakarta.validation.constraints.NotBlank String reason) {
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "Unlock the business day after a failed EOD (reason mandatory, audited)")
    @PostMapping("/reopen")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('BATCH:EOD_RUN')")
    ApiResponse<java.util.Map<String, Object>> reopen(@jakarta.validation.Valid @org.springframework.web.bind.annotation.RequestBody ReopenRequest r) {
        eod.reopenDay(r.reason(), CurrentUser.required().username());
        return ApiResponse.ok(java.util.Map.of("status", "OPEN"));
    }

    @GetMapping
    @PreAuthorize("hasAuthority('BATCH:EOD_RUN') or hasAuthority('AUDIT:VIEW')")
    ApiResponse<Map<String, Object>> status() {
        List<Map<String, Object>> runs = runner.recentRuns();
        return ApiResponse.ok(Map.of("businessDate", businessDate.today(), "locked", businessDate.isLocked(), "runs", runs));
    }
}
