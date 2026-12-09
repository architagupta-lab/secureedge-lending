package in.secureedge.lending.los.credit.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.los.credit.dto.ScorecardSpec;
import in.secureedge.lending.los.credit.dto.ScorecardSpec.Band;
import in.secureedge.lending.los.credit.dto.ScorecardSpec.Grade;
import in.secureedge.lending.los.credit.dto.ScorecardSpec.Param;
import in.secureedge.lending.los.credit.model.ScorecardValidator;
import in.secureedge.lending.los.credit.repository.ScorecardAdminJdbcRepository;
import in.secureedge.lending.los.credit.repository.ScorecardAdminJdbcRepository.Header;
import in.secureedge.lending.los.credit.repository.ScorecardAdminJdbcRepository.ParamRow;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.workflow.api.ConfigChangeAction;
import in.secureedge.lending.platform.workflow.api.ConfigChangeApi;
import in.secureedge.lending.platform.workflow.api.ConfigChangeDto;
import in.secureedge.lending.platform.workflow.api.ConfigChangeHandler;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admin of scorecards (cfg_scorecard*, Blueprint 10.7, 9.1). Versions are immutable: a change is a NEW version that starts on a
 * later date, so every stored score still points at the exact definition that produced it. A version can be deactivated, never
 * edited or deleted. Changes go through maker-checker.
 */
@Service
@RequiredArgsConstructor
public class ScorecardAdminService implements ConfigChangeHandler {

    public static final String TYPE = "SCORECARD";
    private static final String AUDIT = "CFG_SCORECARD";

    private final ScorecardAdminJdbcRepository scorecards;
    private final BusinessDateService businessDate;
    private final ConfigChangeApi changes;
    private final AuditApi audit;
    private final ObjectMapper json;

    /** A stored version with its full definition. */
    public record ScorecardDetail(Long id, int version, boolean active, ScorecardSpec scorecard) {
    }

    /** What is stored with the change: the new definition (CREATE) or the id of the version to deactivate (DELETE). */
    record Payload(Long id, ScorecardSpec scorecard) {
    }

    @Transactional(readOnly = true)
    public List<Header> list() {
        return scorecards.findAll();
    }

    @Transactional(readOnly = true)
    public ScorecardDetail get(Long id) {
        return detail(scorecards.find(id).orElseThrow(() -> new NotFoundException("SCD-404", "Scorecard not found")));
    }

    /** Requests a new version; the version number is given when it is approved. */
    @Transactional
    public ConfigChangeDto requestNewVersion(ScorecardSpec spec, String reason, UserContext maker) {
        ScorecardValidator.validate(spec);
        String scope = spec.productCode() == null || spec.productCode().isBlank() ? "*" : spec.productCode().trim();
        ScorecardSpec clean = new ScorecardSpec(spec.code(), "*".equals(scope) ? null : scope, spec.effectiveFrom(), spec.description(),
                spec.params(), spec.grades());
        return changes.request(TYPE, "NEW|" + clean.code() + "|" + scope, ConfigChangeAction.CREATE,
                json.valueToTree(new Payload(null, clean)), reason, maker);
    }

    @Transactional
    public ConfigChangeDto requestDeactivate(Long id, String reason, UserContext maker) {
        scorecards.find(id).orElseThrow(() -> new NotFoundException("SCD-404", "Scorecard not found"));
        return changes.request(TYPE, "id:" + id, ConfigChangeAction.DELETE, json.valueToTree(new Payload(id, null)), reason, maker);
    }

    // ------------------------------------------------------------------ ConfigChangeHandler

    @Override
    public String configType() {
        return TYPE;
    }

    @Override
    public void validate(ConfigChangeAction action, String configKey, JsonNode payload) {
        Payload p = json.convertValue(payload, Payload.class);
        LocalDate today = businessDate.today();
        switch (action) {
            case CREATE -> validateNewVersion(p.scorecard(), today);
            case DELETE -> validateDeactivation(p.id(), today);
            default -> throw new BusinessException("SCD-111", "Scorecard versions are immutable: request a new version instead");
        }
    }

    @Override
    @Transactional
    public void apply(ConfigChangeAction action, String configKey, JsonNode payload) {
        Payload p = json.convertValue(payload, Payload.class);
        if (action == ConfigChangeAction.CREATE) {
            ScorecardSpec s = p.scorecard();
            int version = scorecards.lockAndMaxVersion(s.code()) + 1;
            Long id = scorecards.insertScorecard(s.code(), version, s.productCode(), s.effectiveFrom(), s.description());
            int order = 1;
            for (Param param : s.params()) {
                Long paramId = scorecards.insertParam(id, param.paramCode(), param.weight(), order++);
                for (Band b : param.bands()) {
                    scorecards.insertBand(paramId, b.from(), b.to(), b.forMissing(), b.points(), b.label());
                }
            }
            for (Grade g : s.grades()) {
                scorecards.insertGrade(id, g.grade(), g.minScore(), g.decision(), g.roiPremium());
            }
            audit.record(AUDIT, id, "CREATE", null, get(scorecards.find(id).orElseThrow()));
        } else if (action == ConfigChangeAction.DELETE) {
            Header before = scorecards.find(p.id()).orElseThrow(() -> new NotFoundException("SCD-404", "Scorecard not found"));
            scorecards.deactivate(p.id());
            audit.record(AUDIT, p.id(), "DEACTIVATE", before, scorecards.find(p.id()).orElseThrow());
        } else {
            throw new IllegalStateException("Unsupported action " + action);
        }
    }

    // ------------------------------------------------------------------ rules

    private void validateNewVersion(ScorecardSpec s, LocalDate today) {
        ScorecardValidator.validate(s);
        if (s.productCode() != null && scorecards.countProduct(s.productCode()) == 0) {
            throw new BusinessException("SCD-109", "Unknown product " + s.productCode());
        }
        if (s.effectiveFrom().isBefore(today)) {
            throw new BusinessException("SCD-108", "effectiveFrom cannot be before today's business date " + today
                    + (" (if this was requested earlier, reject it and request again)"));
        }
        scorecards.latestEffectiveFrom(s.code(), s.productCode()).ifPresent(latest -> {
            if (!s.effectiveFrom().isAfter(latest)) {
                throw new BusinessException("SCD-108", "A new version of " + s.code() + " must start after the current latest version, which starts on "
                        + latest);
            }
        });
    }

    private void validateDeactivation(Long id, LocalDate today) {
        Header h = scorecards.find(id).orElseThrow(() -> new NotFoundException("SCD-404", "Scorecard not found"));
        if (!h.active()) {
            throw new BusinessException("SCD-110", "This version is already inactive");
        }
        boolean applies = !h.effectiveFrom().isAfter(today);
        if (h.productCode() == null && applies && scorecards.countOtherCurrentDefaults(id, today) == 0) {
            throw new BusinessException("SCD-107", "This is the only active default scorecard: products without their own scorecard would "
                    + "have none. Add a new default version first");
        }
    }

    private ScorecardDetail get(Header h) {
        return detail(h);
    }

    private ScorecardDetail detail(Header h) {
        List<Param> params = scorecards.findParams(h.id()).stream().map(this::param).toList();
        List<Grade> grades = scorecards.findGrades(h.id()).stream()
                .map(g -> new Grade(g.grade(), g.minScore(), g.decision(), g.roiPremium())).toList();
        return new ScorecardDetail(h.id(), h.version(), h.active(),
                new ScorecardSpec(h.code(), h.productCode(), h.effectiveFrom(), h.description(), params, grades));
    }

    private Param param(ParamRow r) {
        List<Band> bands = scorecards.findBands(r.id()).stream()
                .map(b -> new Band(b.from(), b.to(), b.forMissing(), b.points(), b.label())).toList();
        return new Param(r.paramCode(), r.weight(), bands);
    }
}
