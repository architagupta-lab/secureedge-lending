package in.secureedge.lending.platform.product.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.product.api.ProductApi;
import in.secureedge.lending.platform.product.model.LoanProduct;
import in.secureedge.lending.platform.product.repository.LoanProductRepository;
import in.secureedge.lending.platform.product.repository.ProductChargeAdminJdbcRepository;
import in.secureedge.lending.platform.product.repository.ProductChargeAdminJdbcRepository.Charge;
import in.secureedge.lending.platform.workflow.api.ConfigChangeAction;
import in.secureedge.lending.platform.workflow.api.ConfigChangeApi;
import in.secureedge.lending.platform.workflow.api.ConfigChangeDto;
import in.secureedge.lending.platform.workflow.api.ConfigChangeHandler;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admin of product charges (cfg_product_charge, Blueprint 8.1, 9.1): processing fee, foreclosure, prepayment, document charges and
 * so on, per product code (shared by every version of the product). Changes go through maker-checker.
 */
@Service
@RequiredArgsConstructor
public class ProductChargeAdminService implements ConfigChangeHandler {

    public static final String TYPE = "PRODUCT_CHARGE";
    private static final String AUDIT = "CFG_PRODUCT_CHARGE";
    private static final Pattern CODE = Pattern.compile("^[A-Z][A-Z0-9_]{2,29}$");
    private static final Set<String> CALC_TYPES = Set.of("FLAT", "PERCENT");
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final int VALUE_SCALE = 4;
    private static final int AMOUNT_SCALE = 2;

    private final LoanProductRepository products;
    private final ProductChargeAdminJdbcRepository charges;
    private final in.secureedge.lending.platform.product.repository.ChargeTypeJdbcRepository chargeTypes;
    private final ConfigChangeApi changes;
    private final AuditApi audit;
    private final ObjectMapper json;

    /** @param value percent (0 to 100) for PERCENT, rupees for FLAT; {@code gstApplicable} defaults to true */
    public record ChargeInput(String calcType, BigDecimal value, BigDecimal minAmount, BigDecimal maxAmount, Boolean gstApplicable) {
    }

    /** What is stored with the change. */
    record Payload(String productCode, String chargeCode, String calcType, BigDecimal value, BigDecimal minAmount, BigDecimal maxAmount,
            Boolean gstApplicable) {
    }

    @Transactional(readOnly = true)
    public List<Charge> list(Long productId) {
        return charges.findByProduct(productOf(productId).getCode());
    }

    /** Adds the charge, or changes it (and re-activates it) when it exists. */
    @Transactional
    public ConfigChangeDto requestUpsert(Long productId, String chargeCode, ChargeInput in, String reason, UserContext maker) {
        String productCode = productOf(productId).getCode();
        ConfigChangeAction action = charges.find(productCode, chargeCode).isPresent() ? ConfigChangeAction.UPDATE : ConfigChangeAction.CREATE;
        Payload p = new Payload(productCode, chargeCode, in.calcType(), in.value(), in.minAmount(), in.maxAmount(),
                in.gstApplicable() == null ? Boolean.TRUE : in.gstApplicable());
        return changes.request(TYPE, key(p), action, json.valueToTree(p), reason, maker);
    }

    @Transactional
    public ConfigChangeDto requestDeactivate(Long productId, String chargeCode, String reason, UserContext maker) {
        Payload p = new Payload(productOf(productId).getCode(), chargeCode, null, null, null, null, null);
        return changes.request(TYPE, key(p), ConfigChangeAction.DELETE, json.valueToTree(p), reason, maker);
    }

    // ------------------------------------------------------------------ ConfigChangeHandler

    @Override
    public String configType() {
        return TYPE;
    }

    @Override
    public void validate(ConfigChangeAction action, String configKey, JsonNode payload) {
        Payload p = json.convertValue(payload, Payload.class);
        if (p.chargeCode() == null || !CODE.matcher(p.chargeCode()).matches()) {
            throw new BusinessException("PCH-101", "chargeCode must be 3 to 30 characters: capital letters, digits and underscore");
        }
        Charge existing = charges.find(p.productCode(), p.chargeCode()).orElse(null);
        if (action == ConfigChangeAction.DELETE) {
            if (existing == null || !existing.active()) {
                throw new BusinessException("PCH-106", "There is no active charge " + p.chargeCode() + " on this product");
            }
            return;
        }
        checkAmounts(p);
        if (chargeTypes.find(p.chargeCode()).filter(ProductApi.ChargeTypeDto::active).isEmpty()) {
            throw new BusinessException("PCH-107", p.chargeCode() + " is not an active charge in the charge master "
                    + "(/api/v1/admin/charge-types) - add it there first");
        }
        if (action == ConfigChangeAction.CREATE && existing != null) {
            throw new BusinessException("PCH-105", "The charge was added since this change was requested: reject it and request again");
        }
        if (action == ConfigChangeAction.UPDATE && existing == null) {
            throw new BusinessException("PCH-105", "The charge no longer exists: reject this change");
        }
    }

    @Override
    @Transactional
    public void apply(ConfigChangeAction action, String configKey, JsonNode payload) {
        Payload p = json.convertValue(payload, Payload.class);
        Charge before = charges.find(p.productCode(), p.chargeCode()).orElse(null);
        switch (action) {
            case CREATE -> {
                Long id = charges.insert(p.productCode(), p.chargeCode(), p.calcType(), p.value(), p.minAmount(), p.maxAmount(),
                        p.gstApplicable());
                audit.record(AUDIT, id, "CREATE", null, charges.find(p.productCode(), p.chargeCode()).orElseThrow());
            }
            case UPDATE -> {
                charges.update(before.id(), p.calcType(), p.value(), p.minAmount(), p.maxAmount(), p.gstApplicable());
                audit.record(AUDIT, before.id(), "UPDATE", before, charges.find(p.productCode(), p.chargeCode()).orElseThrow());
            }
            case DELETE -> {
                charges.deactivate(before.id());
                audit.record(AUDIT, before.id(), "DEACTIVATE", before, charges.find(p.productCode(), p.chargeCode()).orElseThrow());
            }
            default -> throw new IllegalStateException("Unsupported action " + action);
        }
    }

    // ------------------------------------------------------------------ rules

    private static void checkAmounts(Payload p) {
        if (p.calcType() == null || !CALC_TYPES.contains(p.calcType())) {
            throw new BusinessException("PCH-102", "calcType must be one of " + CALC_TYPES);
        }
        if (p.value() == null || p.value().signum() < 0 || tooPrecise(p.value(), VALUE_SCALE)
                || ("PERCENT".equals(p.calcType()) && p.value().compareTo(HUNDRED) > 0)) {
            throw new BusinessException("PCH-103", "value must be 0 or more with at most 4 decimals, and at most 100 for PERCENT");
        }
        BigDecimal min = p.minAmount();
        BigDecimal max = p.maxAmount();
        if ((min != null && (min.signum() < 0 || tooPrecise(min, AMOUNT_SCALE)))
                || (max != null && (max.signum() < 0 || tooPrecise(max, AMOUNT_SCALE)))
                || (min != null && max != null && min.compareTo(max) > 0)) {
            throw new BusinessException("PCH-104", "minAmount and maxAmount must be 0 or more with at most 2 decimals, min not above max");
        }
    }

    private static boolean tooPrecise(BigDecimal v, int scale) {
        return v.stripTrailingZeros().scale() > scale;
    }

    private LoanProduct productOf(Long productId) {
        return products.findById(productId).orElseThrow(() -> new NotFoundException("PRD-404", "Product not found"));
    }

    private static String key(Payload p) {
        return p.productCode() + "|" + p.chargeCode();
    }
}
