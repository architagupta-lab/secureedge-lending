package in.secureedge.lending.lms.loanaccount.controller;

import in.secureedge.lending.lms.loanaccount.service.AccrualGlService;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import java.time.LocalDate;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What the month-end accrual GL booked for a month-end, and how much of it is already reversed (for Accounts to tie out). */
@RestController
@RequestMapping("/api/v1/lms/month-end")
@RequiredArgsConstructor
class AccrualGlController {

    private final AccrualGlService accrualGl;

    @GetMapping("/accrual-gl")
    @PreAuthorize("hasAuthority('REPORT:MIS')")
    ApiResponse<Map<String, Object>> summary(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return ApiResponse.ok(accrualGl.summary(asOf));
    }
}
