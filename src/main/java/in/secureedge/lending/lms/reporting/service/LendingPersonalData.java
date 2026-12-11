package in.secureedge.lending.lms.reporting.service;

import in.secureedge.lending.platform.document.api.DocumentApi;
import in.secureedge.lending.platform.integration.api.DocumentStoragePort;
import in.secureedge.lending.platform.privacy.api.PersonalDataHolder;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Retention and erasure of the lending data of a customer (LOS applications in any role, LMS loans), for the DPDP
 * retention job and erasure requests. One place for the whole lending side, like the other cross-LOS/LMS reports here.
 *
 * <ul>
 *   <li>An application still in progress, or a loan not closed: kept ({@link Instant#MAX}).</li>
 *   <li>Rejected / cancelled / expired application: kept {@code unsuccessful-application-days} after its last status
 *       change (default 5 years - KYC record keeping; confirm with compliance).</li>
 *   <li>Disbursed application: kept {@code closed-loan-days} after the loan's closure (default 8 years - RBI record
 *       keeping for financial records; confirm with compliance).</li>
 * </ul>
 * Erasure removes the applicant's name on applications, employer, names / account numbers returned by KYC checks, the raw
 * bureau report and its summary, and the application's files (uploads of the person; letters / KFS when the person was
 * the primary applicant). Amounts, statuses, dates and the audit trail stay - they identify no one once the customer
 * master is anonymised.
 */
@Component
class LendingPersonalData implements PersonalDataHolder {

    private static final Logger log = LoggerFactory.getLogger(LendingPersonalData.class);
    private static final String OWNER = "LOS_APPLICATION";
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final JdbcTemplate jdbc;
    private final DocumentApi documents;
    private final DocumentStoragePort storage;
    private final Duration unsuccessful;
    private final Duration closedLoan;

    LendingPersonalData(JdbcTemplate jdbc, DocumentApi documents, DocumentStoragePort storage,
            @Value("${secureedge.privacy.retention.unsuccessful-application-days:1825}") int unsuccessfulDays,
            @Value("${secureedge.privacy.retention.closed-loan-days:2920}") int closedLoanDays) {
        this.jdbc = jdbc;
        this.documents = documents;
        this.storage = storage;
        this.unsuccessful = Duration.ofDays(unsuccessfulDays);
        this.closedLoan = Duration.ofDays(closedLoanDays);
    }

    @Override
    public String name() {
        return "Loan applications and loans";
    }

    @Override
    public Optional<Instant> retainUntil(Long customerId) {
        List<Map<String, Object>> apps = jdbc.queryForList("""
                select a.status,
                       (select max(h.at) from los_status_history h where h.application_id = a.id) as last_change,
                       a.created_at,
                       (select c.closed_on from lms_loan_account l join lms_closure c on c.loan_account_id = l.id
                         where l.application_id = a.id) as closed_on,
                       (select l.status from lms_loan_account l where l.application_id = a.id) as loan_status
                from los_applicant p join los_application a on a.id = p.application_id
                where p.customer_id = ?""", customerId);
        if (apps.isEmpty()) {
            return Optional.empty();
        }
        Instant until = Instant.EPOCH;
        for (Map<String, Object> a : apps) {
            String status = (String) a.get("status");
            Instant keep;
            if (List.of("REJECTED", "CANCELLED", "EXPIRED").contains(status)) {
                Timestamp last = a.get("last_change") != null ? (Timestamp) a.get("last_change") : (Timestamp) a.get("created_at");
                keep = last.toInstant().plus(unsuccessful);
            } else if ("DISBURSED".equals(status) && a.get("closed_on") != null) {
                keep = ((java.sql.Date) a.get("closed_on")).toLocalDate().atStartOfDay(IST).toInstant().plus(closedLoan);
            } else if ("DISBURSED".equals(status) && "CANCELLED".equals(a.get("loan_status"))) {
                keep = ((Timestamp) a.get("created_at")).toInstant().plus(unsuccessful);
            } else {
                return Optional.of(Instant.MAX);
            }
            if (keep.isAfter(until)) {
                until = keep;
            }
        }
        return Optional.of(until);
    }

    @Override
    public List<Long> erasureCandidates(Instant now, int limit) {
        Timestamp unsuccessfulCutoff = Timestamp.from(now.minus(unsuccessful));
        java.sql.Date closedCutoff = java.sql.Date.valueOf(now.minus(closedLoan).atZone(IST).toLocalDate());
        return jdbc.queryForList("""
                select distinct p.customer_id from los_applicant p
                where p.display_name <> 'ERASED'
                  and not exists (
                    select 1 from los_applicant p2 join los_application a on a.id = p2.application_id
                    where p2.customer_id = p.customer_id and (
                          a.status not in ('REJECTED','CANCELLED','EXPIRED','DISBURSED')
                       or (a.status in ('REJECTED','CANCELLED','EXPIRED') and coalesce(
                              (select max(h.at) from los_status_history h where h.application_id = a.id), a.created_at) > ?)
                       or (a.status = 'DISBURSED' and not exists (
                              select 1 from lms_loan_account l join lms_closure c on c.loan_account_id = l.id
                              where l.application_id = a.id and c.closed_on < ?))))
                order by p.customer_id limit ?""", Long.class, unsuccessfulCutoff, closedCutoff, limit);
    }

    @Override
    public int erase(Long customerId) {
        int n = 0;
        for (Map<String, Object> p : jdbc.queryForList(
                "select id, application_id, role from los_applicant where customer_id = ?", customerId)) {
            Long applicantId = ((Number) p.get("id")).longValue();
            Long appId = ((Number) p.get("application_id")).longValue();
            n += jdbc.update("update los_applicant set display_name = 'ERASED' where id = ?", applicantId);
            n += jdbc.update("update los_employment_income set employer = null where applicant_id = ?", applicantId);
            n += jdbc.update("""
                    update los_kyc_verification set name_returned = null, account_number = null, ifsc = null
                    where applicant_id = ?""", applicantId);
            n += documents.erase(OWNER, appId, applicantId);
            if ("PRIMARY".equals(p.get("role"))) {
                n += documents.erase(OWNER, appId, null);
            }
        }
        for (Map<String, Object> r : jdbc.queryForList(
                "select id, report_storage_key from los_bureau_report where customer_id = ?", customerId)) {
            String key = (String) r.get("report_storage_key");
            if (key != null && !isShared(key, customerId)) {
                try {
                    storage.delete(key);
                } catch (RuntimeException e) {
                    log.warn("Bureau report blob of customer {} not deleted: {}", customerId, e.toString());
                    throw e;
                }
            }
            n += jdbc.update("update los_bureau_report set report_storage_key = null, summary = null where id = ?", r.get("id"));
        }
        return n;
    }

    /** A reused bureau report row points at the same blob; it is deleted with the last row of this customer only. */
    private boolean isShared(String key, Long customerId) {
        Long others = jdbc.queryForObject("select count(*) from los_bureau_report where report_storage_key = ? and customer_id <> ?",
                Long.class, key, customerId);
        return others != null && others > 0;
    }
}
