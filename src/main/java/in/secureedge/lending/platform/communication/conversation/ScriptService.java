package in.secureedge.lending.platform.communication.conversation;

import in.secureedge.lending.platform.communication.repository.ConversationJdbcRepository;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.conduct.RecoveryConduct;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Voice-bot call scripts: versioned, maker-checker approved (Blueprint 16.5 "scripts / prompts versioned and approved").
 * A script is accepted for approval only if it opens with the automated-call disclosure, offers "talk to a human" /
 * "stop calls", carries the grievance officer when it is a recovery script, and contains no threatening, false or
 * third-party language.
 */
@Service
public class ScriptService {

    private static final String AUDIT = "COM_SCRIPT";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\w+)}");
    private static final Set<String> ALLOWED = Set.of("disclosure", "optOut", "grievance", "bank", "name", "loanNo", "amount",
            "dueDate", "emi", "payLink", "how");

    private final in.secureedge.lending.platform.workflow.api.MakerCheckerApi makerChecker;
    private final ConversationJdbcRepository conversationJdbcRepository;
    private final AuditApi audit;
    private final Clock clock;

    public ScriptService(ConversationJdbcRepository conversationJdbcRepository, AuditApi audit, Clock clock,
            in.secureedge.lending.platform.workflow.api.MakerCheckerApi makerChecker) {
        this.makerChecker = makerChecker;
        this.conversationJdbcRepository = conversationJdbcRepository;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> scripts() {
        return conversationJdbcRepository.findScripts();
    }

    /** New version, submitted for approval (status PENDING). */
    @Transactional
    public Map<String, Object> submit(String code, String language, String purpose, String body, Long makerId) {
        if (!Set.of("REMINDER", "RECOVERY").contains(purpose)) {
            throw new BusinessException("COM-100", "purpose must be REMINDER or RECOVERY");
        }
        List<String> problems = check(purpose, body);
        if (!problems.isEmpty()) {
            throw new BusinessException("COM-105", "Script rejected: " + String.join("; ", problems));
        }
        Integer next = conversationJdbcRepository.nextScriptVersion(code, language);
        Long id = conversationJdbcRepository.insertScript(code, next, language, purpose, body, makerId, Timestamp.from(clock.instant()));
        audit.record(AUDIT, id, "SUBMITTED", null, Map.of("code", code, "version", next, "language", language));
        return script(id);
    }

    /** Checker approves: the previous approved version of the code / language is retired. */
    @Transactional
    public Map<String, Object> approve(Long id, Long checkerId) {
        Map<String, Object> s = script(id);
        if (!"PENDING".equals(s.get("status"))) {
            throw new BusinessException("COM-106", "Only a PENDING script can be approved");
        }
        makerChecker.requireDifferentUser(((Number) s.get("maker_id")).longValue(), checkerId, "COM-107",
                "Maker-checker: the author cannot approve their own script", org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY);
        List<String> problems = check((String) s.get("purpose"), (String) s.get("body"));
        if (!problems.isEmpty()) {
            throw new BusinessException("COM-105", "Script rejected: " + String.join("; ", problems));
        }
        conversationJdbcRepository.markScriptRetiredByCodeAndLanguage(s.get("code"), s.get("language"));
        conversationJdbcRepository.markScriptApproved(checkerId, Timestamp.from(clock.instant()), id);
        audit.record(AUDIT, id, "APPROVED", Map.of("status", "PENDING"), Map.of("status", "APPROVED", "version", s.get("version")));
        return script(id);
    }

    @Transactional
    public Map<String, Object> reject(Long id, String reason, Long checkerId) {
        Map<String, Object> s = script(id);
        if (!"PENDING".equals(s.get("status"))) {
            throw new BusinessException("COM-106", "Only a PENDING script can be rejected");
        }
        conversationJdbcRepository.markScriptRetired(checkerId, id);
        audit.record(AUDIT, id, "REJECTED", null, Map.of("reason", reason));
        return script(id);
    }

    /** @return problems that block approval (empty = acceptable) */
    public static List<String> check(String purpose, String body) {
        List<String> p = new java.util.ArrayList<>();
        String b = body == null ? "" : body.strip();
        if (!b.startsWith("{disclosure}")) {
            p.add("must start with {disclosure} - the bot first says it is an automated call on behalf of the bank");
        }
        if (!b.contains("{optOut}")) {
            p.add("must offer {optOut} - talk to a human / stop calls at any time");
        }
        if ("RECOVERY".equals(purpose) && !b.contains("{grievance}")) {
            p.add("recovery scripts must give the grievance officer ({grievance})");
        }
        Matcher m = PLACEHOLDER.matcher(b);
        while (m.find()) {
            if (!ALLOWED.contains(m.group(1))) {
                p.add("unknown placeholder {" + m.group(1) + "}");
            }
        }
        p.addAll(RecoveryConduct.violations(b).stream().map(v -> "recovery conduct: " + v).toList());
        return p;
    }

    private Map<String, Object> script(Long id) {
        var rows = conversationJdbcRepository.findScriptById(id);
        if (rows.isEmpty()) {
            throw new NotFoundException("COM-404", "Script not found");
        }
        return rows.get(0);
    }
}
