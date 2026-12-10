package in.secureedge.lending.los.documentation.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.los.documentation.model.LegalClause;
import in.secureedge.lending.los.documentation.repository.LegalClauseRepository;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.workflow.api.ConfigChangeAction;
import in.secureedge.lending.platform.workflow.api.ConfigChangeApi;
import in.secureedge.lending.platform.workflow.api.ConfigChangeDto;
import in.secureedge.lending.platform.workflow.api.ConfigChangeHandler;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Task 36: the bank's legal text in the loan agreement and the DP note (cfg_legal_clause). The legal team's wording is
 * entered by an admin and applied only when a second admin approves it (/api/v1/admin/config-changes, type LEGAL_CLAUSE).
 * New wording is used for documents generated after approval; documents already generated keep their text.
 *
 * <p>Agreement clauses 1-6 (loan, repayment, charges, KFS, cooling-off, grievance) are printed from the sanction by the
 * template, so bank clauses start at 7. Both documents are issued in English (the legal master).
 */
@Service
@RequiredArgsConstructor
public class LegalClauseAdminService implements ConfigChangeHandler {

    public static final String TYPE = "LEGAL_CLAUSE";
    private static final String AUDIT = "CFG_LEGAL_CLAUSE";
    private static final Set<String> DOCUMENTS = Set.of("LOAN_AGREEMENT", "DP_NOTE");

    private final LegalClauseRepository clauses;
    private final ConfigChangeApi changes;
    private final AuditApi audit;
    private final ObjectMapper json;

    /** Payload of a LEGAL_CLAUSE change. */
    public record ClauseDto(String documentType, String language, int clauseNo, String title, String body, String legalRef,
            boolean active) {
    }

    @Override
    public String configType() {
        return TYPE;
    }

    @Transactional(readOnly = true)
    public List<ClauseDto> list(String documentType) {
        List<LegalClause> all = documentType == null ? clauses.findAllByOrderByDocumentTypeAscLanguageAscClauseNoAsc()
                : clauses.findByDocumentTypeOrderByLanguageAscClauseNoAsc(documentType);
        return all.stream().map(LegalClauseAdminService::dto).toList();
    }

    @Transactional(readOnly = true)
    public ClauseDto get(String documentType, String language, int clauseNo) {
        return clauses.findByDocumentTypeAndLanguageAndClauseNo(documentType, language, clauseNo).map(LegalClauseAdminService::dto)
                .orElseThrow(() -> new NotFoundException("LGL-404", "No clause " + key(documentType, language, clauseNo)));
    }

    /** Adds or rewords a clause (maker). Nothing changes until another admin approves. */
    @Transactional
    public ConfigChangeDto requestUpsert(String documentType, String language, int clauseNo, String title, String body,
            String legalRef, String reason, UserContext maker) {
        ConfigChangeAction action = clauses.findByDocumentTypeAndLanguageAndClauseNo(documentType, language, clauseNo)
                .isPresent() ? ConfigChangeAction.UPDATE : ConfigChangeAction.CREATE;
        ClauseDto c = new ClauseDto(documentType, language, clauseNo, trim(title), trim(body), trim(legalRef), true);
        return changes.request(TYPE, key(documentType, language, clauseNo), action, json.valueToTree(c), reason, maker);
    }

    /** Withdraws a clause from future documents (maker). */
    @Transactional
    public ConfigChangeDto requestWithdraw(String documentType, String language, int clauseNo, String reason, UserContext maker) {
        ClauseDto c = get(documentType, language, clauseNo);
        return changes.request(TYPE, key(documentType, language, clauseNo), ConfigChangeAction.DELETE, json.valueToTree(c),
                reason, maker);
    }

    @Override
    public void validate(ConfigChangeAction action, String configKey, JsonNode payload) {
        ClauseDto c = json.convertValue(payload, ClauseDto.class);
        if (c.documentType() == null || !DOCUMENTS.contains(c.documentType())) {
            throw new BusinessException("LGL-101", "documentType must be one of " + DOCUMENTS);
        }
        if (!"en".equals(c.language())) {
            throw new BusinessException("LGL-102", "The agreement and the DP note are issued in English (en) - the legal master");
        }
        int min = "LOAN_AGREEMENT".equals(c.documentType()) ? 7 : 1;
        if (c.clauseNo() < min || c.clauseNo() > 99) {
            throw new BusinessException("LGL-103", "clauseNo must be " + min + " to 99"
                    + (min == 7 ? " (clauses 1-6 of the agreement are printed from the sanction)" : ""));
        }
        LegalClause existing = clauses.findByDocumentTypeAndLanguageAndClauseNo(c.documentType(), c.language(), c.clauseNo())
                .orElse(null);
        if (action == ConfigChangeAction.DELETE) {
            if (existing == null || !existing.isActive()) {
                throw new BusinessException("LGL-106", "There is no active clause " + configKey);
            }
            if ("DP_NOTE".equals(c.documentType()) && clauses
                    .findByDocumentTypeAndLanguageAndActiveTrueOrderByClauseNo("DP_NOTE", c.language()).size() <= 1) {
                throw new BusinessException("LGL-107", "The DP note must keep at least one clause (the promise to pay)");
            }
            return;
        }
        if (action == ConfigChangeAction.CREATE && existing != null) {
            throw new BusinessException("LGL-106", "Clause " + configKey + " was added since this change was requested");
        }
        if (action == ConfigChangeAction.UPDATE && existing == null) {
            throw new BusinessException("LGL-106", "Clause " + configKey + " no longer exists");
        }
        if (c.title() == null || c.title().length() < 3 || c.title().length() > 150) {
            throw new BusinessException("LGL-104", "title is required (3 to 150 characters)");
        }
        if (c.body() == null || c.body().length() < 20 || c.body().length() > 4000) {
            throw new BusinessException("LGL-104", "body is required (20 to 4000 characters)");
        }
        if (c.legalRef() == null || c.legalRef().length() < 3 || c.legalRef().length() > 60
                || LegalClause.PLACEHOLDER.equalsIgnoreCase(c.legalRef())) {
            throw new BusinessException("LGL-105", "legalRef (the legal team's approval reference, 3 to 60 characters) is "
                    + "required - PLACEHOLDER is reserved for sample text");
        }
    }

    @Override
    @Transactional
    public void apply(ConfigChangeAction action, String configKey, JsonNode payload) {
        ClauseDto c = json.convertValue(payload, ClauseDto.class);
        LegalClause existing = clauses.findByDocumentTypeAndLanguageAndClauseNo(c.documentType(), c.language(), c.clauseNo())
                .orElse(null);
        ClauseDto before = existing == null ? null : dto(existing);
        LegalClause saved = switch (action) {
            case CREATE -> clauses.save(new LegalClause(c.documentType(), c.language(), c.clauseNo(), c.title(), c.body(),
                    c.legalRef()));
            case UPDATE -> {
                existing.revise(c.title(), c.body(), c.legalRef());
                yield existing;
            }
            case DELETE -> {
                existing.withdraw();
                yield existing;
            }
            default -> throw new IllegalStateException("Unsupported action " + action);
        };
        clauses.flush();
        audit.record(AUDIT, saved.getId(), action.name(), before == null ? null : Map.of("clause", before),
                Map.of("clause", dto(saved)));
    }

    static String key(String documentType, String language, int clauseNo) {
        return documentType + "/" + language + "/" + clauseNo;
    }

    private static String trim(String s) {
        return s == null ? null : s.trim();
    }

    private static ClauseDto dto(LegalClause c) {
        return new ClauseDto(c.getDocumentType(), c.getLanguage(), c.getClauseNo(), c.getTitle(), c.getBody(),
                c.getLegalRef(), c.isActive());
    }
}
