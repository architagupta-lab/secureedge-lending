package in.secureedge.lending.platform.product.controller;

import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.product.service.BenchmarkRateService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Benchmark rates (REPO, T-bill, MCLR ...) for floating-rate loans, with maker-checker. */
@Tag(name = "Admin - Benchmark rates")
@RestController
@RequestMapping("/api/v1/admin/benchmark-rates")
@RequiredArgsConstructor
class BenchmarkRateController {

    private final BenchmarkRateService service;

    record BenchmarkRateRequest(@NotBlank @Pattern(regexp = "[A-Z0-9_]{2,30}") String benchmark,
            @NotNull @DecimalMin("0.01") @Digits(integer = 2, fraction = 6) BigDecimal rate, @NotNull LocalDate effectiveFrom,
            @Size(max = 300) String remarks) {
    }

    record Decision(@NotBlank @Pattern(regexp = "APPROVE|REJECT") String action) {
    }

    @Operation(summary = "Benchmark rate history (all, or one benchmark)")
    @GetMapping
    @PreAuthorize("hasAuthority('ADMIN_BENCHMARK:VIEW')")
    ApiResponse<List<Map<String, Object>>> list(@RequestParam(required = false) String benchmark) {
        return ApiResponse.ok(service.list(benchmark));
    }

    @Operation(summary = "Enter a new benchmark rate (maker) - PENDING until approved")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('ADMIN_BENCHMARK:CREATE')")
    ApiResponse<Map<String, Object>> create(@Valid @RequestBody BenchmarkRateRequest r) {
        return ApiResponse.ok(service.create(r.benchmark(), r.rate(), r.effectiveFrom(), r.remarks(), CurrentUser.required()));
    }

    @Operation(summary = "Approve or reject a pending benchmark rate (checker, not the maker)")
    @PostMapping("/{rateId}/decision")
    @PreAuthorize("hasAuthority('ADMIN_BENCHMARK:APPROVE')")
    ApiResponse<Map<String, Object>> decide(@PathVariable Long rateId, @Valid @RequestBody Decision d) {
        return ApiResponse.ok(service.decide(rateId, d.action(), CurrentUser.required()));
    }
}
