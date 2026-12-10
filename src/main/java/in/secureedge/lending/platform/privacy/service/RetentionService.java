package in.secureedge.lending.platform.privacy.service;

import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.customer.api.CustomerApi;
import in.secureedge.lending.platform.notification.api.NotificationApi;
import in.secureedge.lending.platform.privacy.api.PersonalDataHolder;
import in.secureedge.lending.platform.privacy.dto.PrivacyViews.LogTable;
import in.secureedge.lending.platform.privacy.dto.PrivacyViews.Retention;
import in.secureedge.lending.platform.privacy.dto.PrivacyViews.RetentionView;
import in.secureedge.lending.platform.privacy.repository.PrivacyOpsJdbcRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * DPDP retention: personal data is erased once neither the purpose nor the law needs it.
 *
 * <ul>
 *   <li>Each module that keeps personal data says until when it must keep it ({@link PersonalDataHolder#retainUntil});
 *       a customer is erased only when every module's date has passed and no other data request is open.</li>
 *   <li>Daily job ({@code retention.cron}, on when {@code retention.enabled}): candidates from the holders, erased one
 *       per transaction; ops get a summary. An ERASURE request completes the same way or is refused with the date.</li>
 *   <li>Erasure: each holder erases its part, then the customer master is anonymised; the consent / notice records, the
 *       audit trail and the fact of erasure ({@code prv_erasure}) stay.</li>
 *   <li>Log retention: access, login and integration logs are kept at least a year (DPDP Rules); the configured value
 *       cannot be set lower and integration-log rows younger than a year cannot be deleted (DB trigger).</li>
 * </ul>
 */
@Service
public class RetentionService {

    private static final Logger log = LoggerFactory.getLogger(RetentionService.class);
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final String AUDIT = "PRIVACY";
    private static final int MIN_LOG_DAYS = 365;

    private final ObjectProvider<PersonalDataHolder> holders;
    private final CustomerApi customers;
    private final PrivacyOpsJdbcRepository repo;
    private final NotificationApi notifications;
    private final AuditApi audit;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final boolean enabled;
    private final int batch;

    RetentionService(ObjectProvider<PersonalDataHolder> holders, CustomerApi customers, PrivacyOpsJdbcRepository repo,
            NotificationApi notifications, AuditApi audit, Clock clock,
            org.springframework.transaction.PlatformTransactionManager txManager,
            @Value("${secureedge.privacy.retention.enabled:true}") boolean enabled,
            @Value("${secureedge.privacy.retention.batch-size:200}") int batch,
            @Value("${secureedge.privacy.log-retention-days:365}") int logRetentionDays) {
        if (logRetentionDays < MIN_LOG_DAYS) {
            throw new IllegalStateException("secureedge.privacy.log-retention-days must be at least " + MIN_LOG_DAYS
                    + " (DPDP Rules: logs kept for at least one year)");
        }
        this.holders = holders;
        this.customers = customers;
        this.repo = repo;
        this.notifications = notifications;
        this.audit = audit;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
        this.tx.setPropagationBehavior(Propagation.REQUIRES_NEW.value());
        this.enabled = enabled;
        this.batch = batch;
    }

    // ------------------------------------------------------------------ view

    @Transactional(readOnly = true)
    public RetentionView view(Long customerId) {
        Instant now = clock.instant();
        List<Retention> list = new ArrayList<>();
        Instant latest = null;
        for (PersonalDataHolder h : holders.orderedStream().toList()) {
            Optional<Instant> until = h.retainUntil(customerId);
            list.add(new Retention(h.name(), until.orElse(null)));
            if (until.isPresent() && (latest == null || until.get().isAfter(latest))) {
                latest = until.get();
            }
        }
        boolean erased = repo.isErased(customerId);
        boolean eligible = !erased && (latest == null || !latest.isAfter(now));
        return new RetentionView(customerId, erased, eligible, latest, list);
    }

    @Transactional(readOnly = true)
    public List<LogTable> logs() {
        return repo.logTables(clock.instant().minus(Duration.ofDays(MIN_LOG_DAYS)));
    }

    // ------------------------------------------------------------------ erasure

    /** ERASURE request: erases now or refuses with the date the data must be kept until (PRV-110). */
    @Transactional
    public Map<String, Object> eraseForRequest(Long customerId, Long requestId, Long userId) {
        RetentionView v = view(customerId);
        if (v.erased()) {
            return Map.of("alreadyErased", true);
        }
        if (!v.eligible()) {
            String until = Instant.MAX.equals(v.eligibleFrom()) ? "while an application or loan is open"
                    : "until " + v.eligibleFrom().atZone(IST).toLocalDate();
            throw new BusinessException("PRV-110", "The customer's data must be kept " + until
                    + " (law / open business): reject the request with this reply, or wait");
        }
        return erase(customerId, "REQUEST", requestId, userId);
    }

    @Scheduled(cron = "${secureedge.privacy.retention.cron:0 30 2 * * *}", zone = "Asia/Kolkata")
    void scheduledRun() {
        try {
            run();
        } catch (RuntimeException e) {
            log.error("Retention job failed", e);
        }
    }

    /** One retention pass. @return customers erased */
    public int run() {
        if (!enabled) {
            return 0;
        }
        Instant now = clock.instant();
        Set<Long> candidates = new LinkedHashSet<>();
        for (PersonalDataHolder h : holders.orderedStream().toList()) {
            candidates.addAll(h.erasureCandidates(now, batch));
        }
        int erased = 0;
        int failed = 0;
        for (Long customerId : candidates) {
            try {
                Boolean done = tx.execute(s -> {
                    RetentionView v = view(customerId);
                    if (!v.eligible() || repo.hasOpenRequest(customerId)) {
                        return false;
                    }
                    erase(customerId, "JOB", null, null);
                    return true;
                });
                if (Boolean.TRUE.equals(done)) {
                    erased++;
                }
            } catch (RuntimeException e) {
                failed++;
                log.error("Erasure of customer {} failed", customerId, e);
            }
        }
        if (erased > 0 || failed > 0) {
            notifications.alertOps("Retention: personal data erased", erased + " customer(s) erased after their retention period"
                    + (failed > 0 ? "; " + failed + " failed - see the application log" : "") + ".");
        }
        return erased;
    }

    private Map<String, Object> erase(Long customerId, String trigger, Long requestId, Long userId) {
        Map<String, Object> detail = new LinkedHashMap<>();
        for (PersonalDataHolder h : holders.orderedStream().toList()) {
            detail.put(h.name(), h.erase(customerId));
        }
        detail.put("Customer master", customers.erase(customerId) ? 1 : 0);
        Instant at = clock.instant();
        repo.insertErasure(customerId, trigger, requestId, at, userId, detail.toString());
        audit.record(AUDIT, customerId, "ERASED", null, Map.of("trigger", trigger, "detail", detail.toString()));
        return detail;
    }
}
