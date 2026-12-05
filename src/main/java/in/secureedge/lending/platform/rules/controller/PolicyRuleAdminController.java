package in.secureedge.lending.platform.rules.controller;

import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.rules.service.RulesService;
import in.secureedge.lending.platform.rules.model.PolicyRule;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** /api/v1/admin/policy-rules (Blueprint 9.1). Changing a rule = adding a new version. */
@RestController
@RequestMapping("/api/v1/admin/policy-rules")
@RequiredArgsConstructor
class PolicyRuleAdminController {

    private final RulesService rules;

    record RuleView(Long id, String productCode, String ruleCode, int version, String description, String expression,
            String severity, Integer level, String rejectReasonCode, LocalDate effectiveFrom, boolean active) {
        static RuleView of(PolicyRule r) {
            return new RuleView(r.getId(), r.getProductCode(), r.getRuleCode(), r.getRuleVersion(), r.getDescription(),
                    r.getExpression(), r.getSeverity(), r.getDeviationLevel(), r.getRejectReasonCode(),
                    r.getEffectiveFrom(), r.isActive());
        }
    }

    record NewVersionRequest(String productCode,
            @NotBlank @Pattern(regexp = "^[A-Z0-9_]{3,40}$") String ruleCode,
            @NotBlank @Size(max = 200) String description,
            @NotBlank @Size(max = 500) String expression,
            @NotBlank @Pattern(regexp = "HARD_REJECT|DEVIATION") String severity,
            Integer level, String rejectReasonCode, @NotNull LocalDate effectiveFrom) {
    }

    record Catalogue(List<RuleView> rules, List<String> variables) {
    }

    @GetMapping
    @PreAuthorize("hasAuthority('ADMIN_POLICY:VIEW')")
    ApiResponse<Catalogue> list() {
        return ApiResponse.ok(new Catalogue(rules.listAll().stream().map(RuleView::of).toList(),
                RulesService.CONTEXT_VARIABLES));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('ADMIN_POLICY:UPDATE')")
    ApiResponse<RuleView> addVersion(@Valid @RequestBody NewVersionRequest r) {
        return ApiResponse.ok(RuleView.of(rules.addVersion(r.productCode(), r.ruleCode(), r.description(),
                r.expression(), r.severity(), r.level(), r.rejectReasonCode(), r.effectiveFrom())));
    }
}
