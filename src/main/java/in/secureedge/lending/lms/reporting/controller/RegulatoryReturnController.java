package in.secureedge.lending.lms.reporting.controller;

import in.secureedge.lending.lms.reporting.service.RegulatoryReturnService;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.security.CurrentUser;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Regulatory returns (Blueprint 13.1b): the list with the latest month-end run of each, the run history, and on-demand
 * generation. The file of a run is downloaded with GET /api/v1/reports/requests/{requestId}/download.
 */
@RestController
@RequestMapping("/api/v1/lms/regulatory-returns")
@RequiredArgsConstructor
class RegulatoryReturnController {

    private final RegulatoryReturnService returns;

    @GetMapping
    @PreAuthorize("hasAuthority('REPORT:REGULATORY')")
    ApiResponse<List<Map<String, Object>>> catalogue() {
        return ApiResponse.ok(returns.catalogue());
    }

    @GetMapping("/{code}/runs")
    @PreAuthorize("hasAuthority('REPORT:REGULATORY')")
    ApiResponse<List<Map<String, Object>>> runs(@PathVariable String code) {
        return ApiResponse.ok(returns.runs(code));
    }

    /** Generates the return as at the given month-end; {@code force} generates again when one already exists. */
    @PostMapping("/{code}/generate")
    @PreAuthorize("hasAuthority('REPORT:REGULATORY')")
    ApiResponse<Map<String, Object>> generate(@PathVariable String code,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(defaultValue = "false") boolean force) {
        return ApiResponse.ok(returns.generateOnDemand(code, asOf, force, CurrentUser.required()));
    }
}
