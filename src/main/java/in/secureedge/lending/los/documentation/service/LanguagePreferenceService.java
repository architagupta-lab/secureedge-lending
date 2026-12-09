package in.secureedge.lending.los.documentation.service;

import in.secureedge.lending.los.application.api.ApplicationApi;
import in.secureedge.lending.los.documentation.model.Kfs;
import in.secureedge.lending.los.documentation.model.LanguagePreference;
import in.secureedge.lending.los.documentation.repository.KfsRepository;
import in.secureedge.lending.los.documentation.repository.LanguagePreferenceRepository;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.security.UserContext;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Task 36: the customer's language for documents and SMS. Hindi adds a Hindi KFS next to the English master copy and
 * sends the KFS OTP (and other customer SMS that have a Hindi DLT template) in Hindi.
 *
 * <p>The language can change until the customer accepts the KFS. Changing it while an un-accepted KFS exists
 * regenerates the documents, so the customer is shown (and accepts) the KFS in the chosen language.
 */
@Service
@RequiredArgsConstructor
public class LanguagePreferenceService {

    private static final String AUDIT = "LOS_LANGUAGE";

    private final ApplicationApi applications;
    private final LanguagePreferenceRepository preferences;
    private final KfsRepository kfsRepo;
    private final DocumentationService documentation;
    private final AuditApi audit;

    /** @param regenerated documents were regenerated in the new language (the KFS must be shown again) */
    public record View(Long applicationId, String language, String remarks, Instant updatedAt, boolean explicit,
            boolean regenerated) {
    }

    @Transactional(readOnly = true)
    public View get(Long appId, UserContext user) {
        applications.getVisible(appId, user);
        return view(appId, preferences.findByApplicationId(appId), false);
    }

    @Transactional
    public View set(Long appId, String language, String remarks, UserContext user) {
        var app = applications.getVisible(appId, user);
        if (language == null || !LanguagePreference.SUPPORTED.contains(language)) {
            throw new BusinessException("LANG-101", "language must be en (English) or hi (Hindi)");
        }
        Optional<Kfs> kfs = kfsRepo.findFirstByApplicationIdOrderByIdDesc(appId);
        if (kfs.map(k -> k.getStatus() == Kfs.Status.ACCEPTED).orElse(false)) {
            throw new BusinessException("LANG-102", "The customer has accepted the KFS - the language can no longer change");
        }
        Optional<LanguagePreference> existing = preferences.findByApplicationId(appId);
        String before = existing.map(LanguagePreference::getLanguage).orElse(LanguagePreference.ENGLISH);
        LanguagePreference p = existing.orElseGet(() -> new LanguagePreference(appId, language, remarks));
        p.change(language, remarks);
        preferences.saveAndFlush(p);

        // un-accepted KFS in another language: regenerate so the customer sees it in the chosen language
        boolean regenerate = "SANCTIONED".equals(app.status())
                && kfs.map(k -> k.getStatus() == Kfs.Status.GENERATED && !language.equals(k.getLanguage())).orElse(false);
        if (regenerate) {
            documentation.generate(appId);
        }
        Map<String, Object> after = new HashMap<>();
        after.put("language", language);
        after.put("remarks", remarks);
        after.put("documentsRegenerated", regenerate);
        audit.record(AUDIT, appId, "LANGUAGE_SET", Map.of("language", before), after);
        return view(appId, Optional.of(p), regenerate);
    }

    private static View view(Long appId, Optional<LanguagePreference> p, boolean regenerated) {
        return new View(appId, p.map(LanguagePreference::getLanguage).orElse(LanguagePreference.ENGLISH),
                p.map(LanguagePreference::getRemarks).orElse(null),
                p.map(x -> x.getUpdatedAt() != null ? x.getUpdatedAt() : x.getCreatedAt()).orElse(null), p.isPresent(),
                regenerated);
    }
}
