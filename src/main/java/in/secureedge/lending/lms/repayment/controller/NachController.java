package in.secureedge.lending.lms.repayment.controller;

import in.secureedge.lending.lms.repayment.service.NachService;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** NACH presentations per loan and sponsor-bank response ingestion. */
@Tag(name = "LMS - NACH")
@RestController
@RequiredArgsConstructor
class NachController {

    private final NachService nach;

    record Item(@NotNull Long presentationId, @NotNull @Pattern(regexp = "SUCCESS|BOUNCED") String status,
            @Size(max = 10) String reasonCode, @Size(max = 40) String utr) {
    }

    record ResponseFile(@NotEmpty @Size(max = 5000) List<@Valid Item> items) {
    }

    @Operation(summary = "Ingest sponsor-bank NACH / AutoPay results (idempotent per presentation)")
    @PostMapping("/api/v1/lms/nach/responses")
    @PreAuthorize("hasAuthority('LMS_NACH:RESPONSE')")
    ApiResponse<Map<String, Integer>> ingest(@Valid @RequestBody ResponseFile f) {
        return ApiResponse.ok(Map.of("processed", nach.ingest(f.items().stream()
                .map(i -> new NachService.Response(i.presentationId(), i.status(), i.reasonCode(), i.utr())).toList())));
    }

    @Operation(summary = "Presentations awaiting a response")
    @GetMapping("/api/v1/lms/nach/pending")
    @PreAuthorize("hasAuthority('LMS_NACH:RESPONSE')")
    ApiResponse<List<Map<String, Object>>> pending() {
        return ApiResponse.ok(nach.pending());
    }

    @GetMapping("/api/v1/lms/loan-accounts/{id}/nach")
    @PreAuthorize("hasAuthority('LMS_LOAN:VIEW')")
    ApiResponse<List<Map<String, Object>>> list(@PathVariable Long id) {
        return ApiResponse.ok(nach.list(id));
    }
}
