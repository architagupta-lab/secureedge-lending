package in.secureedge.lending.platform.workflow.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.workflow.api.ConfigChangeAction;
import in.secureedge.lending.platform.workflow.api.ConfigChangeApi;
import in.secureedge.lending.platform.workflow.api.ConfigChangeDto;
import in.secureedge.lending.platform.workflow.api.ConfigChangeHandler;
import in.secureedge.lending.platform.workflow.repository.DelegationAdminJdbcRepository;
import in.secureedge.lending.platform.workflow.repository.DelegationAdminJdbcRepository.Rule;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admin of the delegation matrix (Blueprint 10.9): who may approve how much, at which branch level. Changes go through
 * maker-checker. The matrix must stay a ladder: within one product (or the defaults) a higher rank never has a smaller
 * limit than a lower one, and at least one default row must stay active or sanctions could not be routed (WF-102).
 */
@Service
@RequiredArgsConstructor
public class DelegationAdminService implements ConfigChangeHandler {

    public static final String TYPE = "DELEGATION";
    private static final String AUDIT = "CFG_DELEGATION_MATRIX";
    private static final Set<String> BRANCH_TYPES = Set.of("BRANCH", "RO", "HO");
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("999999999999999.99");
    private static final int MAX_LEVEL = 3;
    private static final int MAX_RANK = 99;

    private final DelegationAdminJdbcRepository rules;
    private final ConfigChangeApi changes;
    private final AuditApi audit;
    private final ObjectMapper json;

    /** @param productCode null = default for every product without its own rows */
    public record RuleInput(String productCode, String roleCode, String branchType, BigDecimal maxAmount, Integer maxDeviationLevel,
            Integer rank) {
    }

    /** What is stored with the change; {@code id} is set for UPDATE and DELETE. */
    record Payload(Long id, String productCode, String roleCode, String branchType, BigDecimal maxAmount, Integer maxDeviationLevel,
            Integer rank) {
    }

    @Transactional(readOnly = true)
    public List<Rule> list() {
        return rules.findAll();
    }

    @Transactional
    public ConfigChangeDto requestCreate(RuleInput in, String reason, UserContext maker) {
        Payload p = new Payload(null, blankToNull(in.productCode()), in.roleCode(), in.branchType(), in.maxAmount(),
                in.maxDeviationLevel(), in.rank());
        String key = (p.productCode() == null ? "*" : p.productCode()) + "|" + p.roleCode() + "|" + p.branchType();
        return changes.request(TYPE, key, ConfigChangeAction.CREATE, json.valueToTree(p), reason, maker);
    }

    @Transactional
    public ConfigChangeDto requestUpdate(Long id, RuleInput in, String reason, UserContext maker) {
        Rule existing = rules.find(id).orElseThrow(() -> new NotFoundException("DLG-404", "Delegation rule not found"));
        Payload p = new Payload(id, blankToNull(in.productCode()), in.roleCode(), in.branchType(), in.maxAmount(),
                in.maxDeviationLevel(), in.rank());
        if (!java.util.Objects.equals(existing.productCode(), p.productCode())) {
            throw new BusinessException("DLG-111", "The product of a rule cannot change: deactivate it and add a new rule");
        }
        return changes.request(TYPE, "id:" + id, ConfigChangeAction.UPDATE, json.valueToTree(p), reason, maker);
    }

    @Transactional
    public ConfigChangeDto requestDeactivate(Long id, String reason, UserContext maker) {
        rules.find(id).orElseThrow(() -> new NotFoundException("DLG-404", "Delegation rule not found"));
        return changes.request(TYPE, "id:" + id, ConfigChangeAction.DELETE, json.valueToTree(new Payload(id, null, null, null, null, null,
                null)), reason, maker);
    }

    // ------------------------------------------------------------------ ConfigChangeHandler

    @Override
    public String configType() {
        return TYPE;
    }

    @Override
    public void validate(ConfigChangeAction action, String configKey, JsonNode payload) {
        Payload p = json.convertValue(payload, Payload.class);
        if (action == ConfigChangeAction.DELETE) {
            Rule r = rules.find(p.id()).orElseThrow(() -> new NotFoundException("DLG-404", "Delegation rule not found"));
            if (!r.active()) {
                throw new BusinessException("DLG-110", "This rule is already inactive");
            }
            if (r.productCode() == null && rules.findActiveInScope(null).stream().noneMatch(o -> !o.id().equals(r.id()))) {
                throw new BusinessException("DLG-109", "At least one default rule must stay active, or no sanction could be routed");
            }
            return;
        }
        checkFields(p);
        Long ownId = action == ConfigChangeAction.UPDATE ? p.id() : null;
        if (ownId != null) {
            Rule existing = rules.find(ownId).orElseThrow(() -> new NotFoundException("DLG-404", "Delegation rule not found"));
            if (!java.util.Objects.equals(existing.productCode(), p.productCode())) {
                throw new BusinessException("DLG-111", "The product of a rule cannot change: deactivate it and add a new rule");
            }
        }
        List<Rule> ladder = new ArrayList<>(rules.findActiveInScope(p.productCode()).stream().filter(r -> !r.id().equals(ownId)).toList());
        for (Rule r : ladder) {
            if (r.roleCode().equals(p.roleCode()) && r.branchType().equals(p.branchType())) {
                throw new BusinessException("DLG-107", "There is already an active rule for this product, role and branch level");
            }
        }
        ladder.add(new Rule(ownId, p.productCode(), p.roleCode(), p.branchType(), p.maxAmount(), p.maxDeviationLevel(), p.rank(), true));
        checkLadder(ladder);
    }

    @Override
    @Transactional
    public void apply(ConfigChangeAction action, String configKey, JsonNode payload) {
        Payload p = json.convertValue(payload, Payload.class);
        switch (action) {
            case CREATE -> {
                Long id = rules.insert(p.productCode(), p.roleCode(), p.branchType(), p.maxAmount(), p.maxDeviationLevel(), p.rank());
                audit.record(AUDIT, id, "CREATE", null, rules.find(id).orElseThrow());
            }
            case UPDATE -> {
                Rule before = rules.find(p.id()).orElseThrow(() -> new NotFoundException("DLG-404", "Delegation rule not found"));
                rules.update(p.id(), p.roleCode(), p.branchType(), p.maxAmount(), p.maxDeviationLevel(), p.rank());
                audit.record(AUDIT, p.id(), "UPDATE", before, rules.find(p.id()).orElseThrow());
            }
            case DELETE -> {
                Rule before = rules.find(p.id()).orElseThrow(() -> new NotFoundException("DLG-404", "Delegation rule not found"));
                rules.deactivate(p.id());
                audit.record(AUDIT, p.id(), "DEACTIVATE", before, rules.find(p.id()).orElseThrow());
            }
            default -> throw new IllegalStateException("Unsupported action " + action);
        }
    }

    // ------------------------------------------------------------------ rules

    private void checkFields(Payload p) {
        if (p.roleCode() == null || rules.countRole(p.roleCode()) == 0) {
            throw new BusinessException("DLG-101", "Unknown role " + p.roleCode());
        }
        if (p.branchType() == null || !BRANCH_TYPES.contains(p.branchType())) {
            throw new BusinessException("DLG-102", "branchType must be one of " + BRANCH_TYPES);
        }
        if (p.maxAmount() == null || p.maxAmount().signum() <= 0 || p.maxAmount().compareTo(MAX_AMOUNT) > 0
                || p.maxAmount().stripTrailingZeros().scale() > 2) {
            throw new BusinessException("DLG-103", "maxAmount must be more than 0, with at most 2 decimals");
        }
        if (p.maxDeviationLevel() == null || p.maxDeviationLevel() < 0 || p.maxDeviationLevel() > MAX_LEVEL) {
            throw new BusinessException("DLG-104", "maxDeviationLevel must be between 0 and " + MAX_LEVEL);
        }
        if (p.rank() == null || p.rank() < 1 || p.rank() > MAX_RANK) {
            throw new BusinessException("DLG-105", "rank must be between 1 and " + MAX_RANK + " (1 = lowest authority)");
        }
        if (p.productCode() != null && rules.countProduct(p.productCode()) == 0) {
            throw new BusinessException("DLG-106", "Unknown product " + p.productCode());
        }
    }

    /** Ranks are unique, and amount and deviation level never fall as the rank rises. */
    static void checkLadder(List<Rule> active) {
        List<Rule> byRank = active.stream().sorted(java.util.Comparator.comparingInt(Rule::rank)).toList();
        for (int i = 1; i < byRank.size(); i++) {
            Rule lower = byRank.get(i - 1);
            Rule higher = byRank.get(i);
            if (lower.rank() == higher.rank()) {
                throw new BusinessException("DLG-108", "Rank " + higher.rank() + " is already used in this product's matrix");
            }
            if (higher.maxAmount().compareTo(lower.maxAmount()) < 0 || higher.maxDeviationLevel() < lower.maxDeviationLevel()) {
                throw new BusinessException("DLG-108", "A higher rank cannot have a smaller amount or deviation level than a lower rank");
            }
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
