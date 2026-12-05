package in.secureedge.lending.los.sanction.controller;

import in.secureedge.lending.los.sanction.service.SanctionService;
import in.secureedge.lending.los.sanction.service.SanctionService.ConditionInput;
import in.secureedge.lending.los.sanction.service.SanctionService.Terms;
import in.secureedge.lending.los.sanction.dto.SanctionViews;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Sanction APIs (Blueprint 9.2: POST /decision with action APPROVE / REJECT / SEND_BACK / RECOMMEND). */
@Tag(name = "LOS - Sanction")
@RestController
@RequestMapping("/api/v1/los/applications/{id}")
@RequiredArgsConstructor
class SanctionController {

    private final SanctionService sanction;

    record ConditionRequest(@NotBlank @Size(max = 500) String text,
            @NotBlank @Pattern(regexp = "PRE_DISBURSAL|POST_DISBURSAL") String type) {
    }

    record DecisionRequest(@NotBlank @Pattern(regexp = "APPROVE|REJECT|SEND_BACK|RECOMMEND") String action,
            @DecimalMin("1.00") BigDecimal amount, @DecimalMin("0.0") @DecimalMax("60.0") BigDecimal roi, Integer tenure,
            @Size(max = 1000) String remarks, String reasonCode, List<@Valid ConditionRequest> conditions) {
    }

    record ReviseRequest(@DecimalMin("1.00") BigDecimal amount, @DecimalMin("0.0") @DecimalMax("60.0") BigDecimal roi,
            Integer tenure, @NotBlank @Size(max = 1000) String remarks, List<@Valid ConditionRequest> conditions) {
    }

    record ResolveRequest(@NotBlank @Size(min = 5, max = 1000) String response,
            @NotBlank @Pattern(regexp = "UNDERWRITING|DOCS_PENDING") String target) {
    }

    record DecisionResponse(String result, SanctionViews.Summary sanction) {
    }

    @Operation(summary = "Sanction view: defaults, authorities, sanctions, query")
    @GetMapping("/sanction")
    @PreAuthorize("hasAuthority('LOS_APPLICATION:VIEW') or hasAuthority('LOS_APPLICATION:VIEW_BRANCH')")
    ApiResponse<SanctionViews.Summary> summary(@PathVariable Long id) {
        return ApiResponse.ok(sanction.summary(id, CurrentUser.required()));
    }

    @Operation(summary = "Sanction decision")
    @PostMapping("/decision")
    @PreAuthorize("hasAuthority('LOS_SANCTION:DECIDE')")
    ApiResponse<DecisionResponse> decide(@PathVariable Long id, @Valid @RequestBody DecisionRequest r) {
        var user = CurrentUser.required();
        String result = switch (r.action()) {
            case "APPROVE" -> {
                require(r.amount() != null && r.roi() != null && r.tenure() != null, "Amount, ROI and tenure are required");
                sanction.approve(id, new Terms(r.amount(), r.roi(), r.tenure(), conditions(r.conditions()), r.remarks()), user);
                yield "SANCTIONED";
            }
            case "REJECT" -> {
                require(r.reasonCode() != null && !r.reasonCode().isBlank(), "A rejection reason is required");
                sanction.reject(id, r.reasonCode(), r.remarks(), user);
                yield "REJECTED";
            }
            case "SEND_BACK" -> {
                require(r.remarks() != null && r.remarks().trim().length() >= 5, "Write the query (min 5 characters)");
                sanction.sendBack(id, r.remarks().trim(), user);
                yield "QUERY_RAISED";
            }
            default -> {
                require(r.amount() != null && r.remarks() != null && !r.remarks().isBlank(),
                        "Amount and recommendation remarks are required");
                yield "RECOMMENDED_TO_" + sanction.recommend(id, r.amount(), r.remarks(), user);
            }
        };
        return ApiResponse.ok(new DecisionResponse(result, sanction.summary(id, user)));
    }

    @Operation(summary = "Re-sanction (new terms, previous sanction superseded)")
    @PostMapping("/sanction/revise")
    @PreAuthorize("hasAuthority('LOS_SANCTION:DECIDE')")
    ApiResponse<SanctionViews.Summary> revise(@PathVariable Long id, @Valid @RequestBody ReviseRequest r) {
        var user = CurrentUser.required();
        require(r.amount() != null && r.roi() != null && r.tenure() != null, "Amount, ROI and tenure are required");
        sanction.revise(id, new Terms(r.amount(), r.roi(), r.tenure(), conditions(r.conditions()), r.remarks()), user);
        return ApiResponse.ok(sanction.summary(id, user));
    }

    @Operation(summary = "Answer a sanction query and send the case back")
    @PostMapping("/query/resolve")
    @PreAuthorize("hasAuthority('LOS_QUERY:RESOLVE')")
    ApiResponse<SanctionViews.Summary> resolve(@PathVariable Long id, @Valid @RequestBody ResolveRequest r) {
        var user = CurrentUser.required();
        sanction.resolveQuery(id, r.response(), r.target(), user);
        return ApiResponse.ok(sanction.summary(id, user));
    }

    private static List<ConditionInput> conditions(List<ConditionRequest> in) {
        return in == null ? List.of() : in.stream().map(c -> new ConditionInput(c.text(), c.type())).toList();
    }

    private static void require(boolean ok, String msg) {
        if (!ok) {
            throw new BusinessException("SAN-108", msg);
        }
    }
}
