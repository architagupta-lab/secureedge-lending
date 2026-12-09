package in.secureedge.lending.platform.product.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.product.api.ProductApi.ChargeTypeDto;
import in.secureedge.lending.platform.product.repository.ChargeTypeJdbcRepository;
import in.secureedge.lending.platform.workflow.api.ConfigChangeAction;
import in.secureedge.lending.platform.workflow.api.ConfigChangeApi;
import in.secureedge.lending.platform.workflow.api.ConfigChangeDto;
import in.secureedge.lending.platform.workflow.api.ConfigChangeHandler;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Charge master (cfg_charge_type, task 32): the bank's list of charges - name, when each is levied, GST default and free
 * document copies. Changes go through the configuration maker-checker (/api/v1/admin/config-changes).
 *
 * <p>System levy points (SANCTION, EOD_OVERDUE, NACH_BOUNCE, FORECLOSURE, PREPAYMENT) are wired in code to one charge
 * each, so their entries can be renamed but not moved to another levy point or deactivated.
 */
@Service
@RequiredArgsConstructor
public class ChargeTypeAdminService implements ConfigChangeHandler {

    public static final String TYPE = "CHARGE_TYPE";
    private static final String AUDIT = "CFG_CHARGE_TYPE";
    private static final Pattern CODE = Pattern.compile("^[A-Z][A-Z0-9_]{2,29}$");
    private static final Set<String> LEVY_POINTS = Set.of("DISBURSAL", "DUE_DATE_CHANGE", "DOCUMENT_ISSUE", "MANUAL");
    private static final Set<String> SYSTEM_CODES = Set.of("PROCESSING_FEE", "PENAL_CHARGE", "BOUNCE_CHARGE",
            "FORECLOSURE_CHARGE", "PREPAYMENT_CHARGE");
    private static final Set<String> DOCUMENTS = Set.of("NOC", "SOA", "INTEREST_CERTIFICATE", "REPAYMENT_SCHEDULE");

    private final ChargeTypeJdbcRepository types;
    private final in.secureedge.lending.platform.product.repository.LoanProductRepository products;
    private final ConfigChangeApi changes;
    private final AuditApi audit;
    private final ObjectMapper json;

    public record ChargeTypeInput(String name, String description, String levyPoint, String documentType, Integer freePerYear,
            Boolean manualAllowed, Boolean gstDefault) {
    }

    @Transactional(readOnly = true)
    public List<ChargeTypeDto> list() {
        return types.findAll();
    }

    @Transactional(readOnly = true)
    public ChargeTypeDto get(String code) {
        return types.find(code).orElseThrow(() -> new NotFoundException("CHT-404", "No charge type " + code));
    }

    /** The product's active charges with names, levy points and amounts. */
    @Transactional(readOnly = true)
    public Map<String, Object> scheduleOfCharges(String productCode) {
        if (!products.existsByCode(productCode)) {
            throw new NotFoundException("PRD-404", "Product not found");
        }
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("productCode", productCode);
        out.put("charges", types.scheduleOfCharges(productCode));
        return out;
    }

    /** Adds the charge type, or changes (and re-activates) it when it exists. Nothing changes until another admin approves. */
    @Transactional
    public ConfigChangeDto requestUpsert(String code, ChargeTypeInput in, String reason, UserContext maker) {
        ConfigChangeAction action = types.find(code).isPresent() ? ConfigChangeAction.UPDATE : ConfigChangeAction.CREATE;
        ChargeTypeDto t = new ChargeTypeDto(code, in.name(), in.description(), in.levyPoint(), in.documentType(),
                in.freePerYear(), Boolean.TRUE.equals(in.manualAllowed()), in.gstDefault() == null || in.gstDefault(), true);
        return changes.request(TYPE, code, action, json.valueToTree(t), reason, maker);
    }

    @Transactional
    public ConfigChangeDto requestDeactivate(String code, String reason, UserContext maker) {
        ChargeTypeDto t = get(code);
        return changes.request(TYPE, code, ConfigChangeAction.DELETE, json.valueToTree(t), reason, maker);
    }

    // ------------------------------------------------------------------ ConfigChangeHandler

    @Override
    public String configType() {
        return TYPE;
    }

    @Override
    public void validate(ConfigChangeAction action, String configKey, JsonNode payload) {
        ChargeTypeDto t = json.convertValue(payload, ChargeTypeDto.class);
        if (t.code() == null || !CODE.matcher(t.code()).matches()) {
            throw new BusinessException("CHT-101", "code must be 3 to 30 characters: capital letters, digits and underscore");
        }
        ChargeTypeDto existing = types.find(t.code()).orElse(null);
        boolean system = SYSTEM_CODES.contains(t.code());
        if (action == ConfigChangeAction.DELETE) {
            if (existing == null || !existing.active()) {
                throw new BusinessException("CHT-106", "There is no active charge type " + t.code());
            }
            if (system) {
                throw new BusinessException("CHT-105", t.code() + " is levied by the system and cannot be deactivated");
            }
            return;
        }
        if (action == ConfigChangeAction.CREATE && existing != null) {
            throw new BusinessException("CHT-107", "Charge type " + t.code() + " was added since this change was requested");
        }
        if (action == ConfigChangeAction.UPDATE && existing == null) {
            throw new BusinessException("CHT-107", "Charge type " + t.code() + " no longer exists");
        }
        if (t.name() == null || t.name().isBlank() || t.name().length() > 100) {
            throw new BusinessException("CHT-102", "name is required (at most 100 characters)");
        }
        if (system) {
            if (existing == null || !existing.levyPoint().equals(t.levyPoint()) || t.documentType() != null || t.manualAllowed()) {
                throw new BusinessException("CHT-105", t.code() + " is levied by the system: only its name, description and "
                        + "GST default can change");
            }
            return;
        }
        if (t.levyPoint() == null || !LEVY_POINTS.contains(t.levyPoint())) {
            throw new BusinessException("CHT-103", "levyPoint must be one of " + LEVY_POINTS);
        }
        boolean document = "DOCUMENT_ISSUE".equals(t.levyPoint());
        if (document != (t.documentType() != null) || (document && !DOCUMENTS.contains(t.documentType()))) {
            throw new BusinessException("CHT-104", "documentType " + DOCUMENTS + " is required for DOCUMENT_ISSUE and only there");
        }
        if (document && (t.freePerYear() == null || t.freePerYear() < 0 || t.freePerYear() > 99)) {
            throw new BusinessException("CHT-104", "freePerYear (0 to 99) is required for a document charge");
        }
        if (!document && t.freePerYear() != null) {
            throw new BusinessException("CHT-104", "freePerYear applies to document charges only");
        }
        if (document && types.documentTypeTakenByOther(t.documentType(), t.code())) {
            throw new BusinessException("CHT-108", "Another active charge type is already used for " + t.documentType());
        }
    }

    @Override
    @Transactional
    public void apply(ConfigChangeAction action, String configKey, JsonNode payload) {
        ChargeTypeDto t = json.convertValue(payload, ChargeTypeDto.class);
        ChargeTypeDto before = types.find(t.code()).orElse(null);
        switch (action) {
            case CREATE -> types.insert(t);
            case UPDATE -> types.update(t);
            case DELETE -> types.deactivate(t.code());
            default -> throw new IllegalStateException("Unsupported action " + action);
        }
        audit.record(AUDIT, null, action.name(), before == null ? null : Map.of("type", before),
                Map.of("type", types.find(t.code()).orElseThrow()));
    }
}
