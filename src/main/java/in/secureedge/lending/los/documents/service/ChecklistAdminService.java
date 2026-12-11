package in.secureedge.lending.los.documents.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.los.documents.repository.ChecklistAdminJdbcRepository;
import in.secureedge.lending.los.documents.repository.ChecklistAdminJdbcRepository.Item;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.masters.api.MastersApi;
import in.secureedge.lending.platform.product.api.ProductApi;
import in.secureedge.lending.platform.workflow.api.ConfigChangeAction;
import in.secureedge.lending.platform.workflow.api.ConfigChangeApi;
import in.secureedge.lending.platform.workflow.api.ConfigChangeDto;
import in.secureedge.lending.platform.workflow.api.ConfigChangeHandler;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admin of the document checklist (cfg_document_checklist, Blueprint 8.1, 9.1) per product. A product row adds to the defaults
 * (rows with no product), and a product row for the same role and document type overrides the default, for example to make it
 * optional. The all-product defaults stay managed by migrations. Changes go through maker-checker.
 */
@Service
@RequiredArgsConstructor
public class ChecklistAdminService implements ConfigChangeHandler {

    public static final String TYPE = "DOC_CHECKLIST";
    private static final String AUDIT = "CFG_DOCUMENT_CHECKLIST";
    private static final Set<String> ROLES = Set.of("PRIMARY", "CO_APPLICANT", "GUARANTOR");
    private static final int MAX_SORT = 999;

    private final ChecklistAdminJdbcRepository checklist;
    private final ProductApi productApi;
    private final MastersApi masters;
    private final ConfigChangeApi changes;
    private final AuditApi audit;
    private final ObjectMapper json;

    /** The product's own rows (including inactive ones) and the all-product defaults they add to or override. */
    public record ProductChecklist(String productCode, List<Item> items, List<Item> defaults) {
    }

    public record ItemInput(Boolean mandatory, Integer sortOrder) {
    }

    /** What is stored with the change. */
    record Payload(String productCode, String applicantRole, String docType, Boolean mandatory, Integer sortOrder,
            String employmentType) {
    }

    @Transactional(readOnly = true)
    public ProductChecklist get(Long productId) {
        String code = productCode(productId);
        return new ProductChecklist(code, checklist.findByProduct(code), checklist.findDefaults());
    }

    /** Adds the document to the product's checklist, or changes it (and re-activates it) when it exists. */
    @Transactional
    public ConfigChangeDto requestUpsert(Long productId, String applicantRole, String docType, ItemInput in, String reason,
            UserContext maker) {
        return requestUpsert(productId, applicantRole, docType, null, in, reason, maker);
    }

    /** Same, for applicants of one employment type only ({@code null} = every applicant). */
    @Transactional
    public ConfigChangeDto requestUpsert(Long productId, String applicantRole, String docType, String employmentType, ItemInput in,
            String reason, UserContext maker) {
        String code = productCode(productId);
        String emp = blankToNull(employmentType);
        ConfigChangeAction action = checklist.find(code, applicantRole, docType, emp).isPresent() ? ConfigChangeAction.UPDATE
                : ConfigChangeAction.CREATE;
        Payload p = new Payload(code, applicantRole, docType, in.mandatory(), in.sortOrder(), emp);
        return changes.request(TYPE, key(p), action, json.valueToTree(p), reason, maker);
    }

    @Transactional
    public ConfigChangeDto requestDeactivate(Long productId, String applicantRole, String docType, String reason, UserContext maker) {
        return requestDeactivate(productId, applicantRole, docType, null, reason, maker);
    }

    @Transactional
    public ConfigChangeDto requestDeactivate(Long productId, String applicantRole, String docType, String employmentType,
            String reason, UserContext maker) {
        Payload p = new Payload(productCode(productId), applicantRole, docType, null, null, blankToNull(employmentType));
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
        if (p.applicantRole() == null || !ROLES.contains(p.applicantRole())) {
            throw new BusinessException("CHK-101", "applicantRole must be one of " + ROLES);
        }
        if (p.employmentType() != null && !masters.isActiveLookup("EMPLOYMENT_TYPE", p.employmentType())) {
            throw new BusinessException("CHK-106", "Unknown or inactive employment type " + p.employmentType());
        }
        Item existing = checklist.find(p.productCode(), p.applicantRole(), p.docType(), p.employmentType()).orElse(null);
        if (action == ConfigChangeAction.DELETE) {
            if (existing == null || !existing.active()) {
                throw new BusinessException("CHK-105", "This product has no active " + p.docType() + " row for " + p.applicantRole());
            }
            return;
        }
        if (p.docType() == null || !masters.isActiveLookup("DOCUMENT_TYPE", p.docType())) {
            throw new BusinessException("CHK-102", "Unknown or inactive document type " + p.docType());
        }
        if (p.mandatory() == null || p.sortOrder() == null || p.sortOrder() < 0 || p.sortOrder() > MAX_SORT) {
            throw new BusinessException("CHK-103", "mandatory is required and sortOrder must be between 0 and " + MAX_SORT);
        }
        if (action == ConfigChangeAction.CREATE && existing != null) {
            throw new BusinessException("CHK-104", "The row was added since this change was requested: reject it and request again");
        }
        if (action == ConfigChangeAction.UPDATE && existing == null) {
            throw new BusinessException("CHK-104", "The row no longer exists: reject this change");
        }
    }

    @Override
    @Transactional
    public void apply(ConfigChangeAction action, String configKey, JsonNode payload) {
        Payload p = json.convertValue(payload, Payload.class);
        Item before = checklist.find(p.productCode(), p.applicantRole(), p.docType(), p.employmentType()).orElse(null);
        switch (action) {
            case CREATE -> {
                Long id = checklist.insert(p.productCode(), p.applicantRole(), p.docType(), p.mandatory(), p.sortOrder(),
                        p.employmentType());
                audit.record(AUDIT, id, "CREATE", null,
                        checklist.find(p.productCode(), p.applicantRole(), p.docType(), p.employmentType()).orElseThrow());
            }
            case UPDATE -> {
                checklist.update(before.id(), p.mandatory(), p.sortOrder());
                audit.record(AUDIT, before.id(), "UPDATE", before,
                        checklist.find(p.productCode(), p.applicantRole(), p.docType(), p.employmentType()).orElseThrow());
            }
            case DELETE -> {
                checklist.deactivate(before.id());
                audit.record(AUDIT, before.id(), "DEACTIVATE", before,
                        checklist.find(p.productCode(), p.applicantRole(), p.docType(), p.employmentType()).orElseThrow());
            }
            default -> throw new IllegalStateException("Unsupported action " + action);
        }
    }

    private String productCode(Long productId) {
        return productApi.findById(productId).orElseThrow(() -> new NotFoundException("PRD-404", "Product not found")).code();
    }

    private static String key(Payload p) {
        return p.productCode() + "|" + p.applicantRole() + "|" + p.docType() + (p.employmentType() == null ? "" : "|" + p.employmentType());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
