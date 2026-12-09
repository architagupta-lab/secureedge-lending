package in.secureedge.lending.lms.servicing.service;

import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi.LoanView;
import in.secureedge.lending.lms.servicing.repository.ServicingRequestJdbcRepository;
import in.secureedge.lending.lms.servicing.repository.ServicingRequestJdbcRepository.DueDatePlan;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.exception.AccessDeniedBusinessException;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.security.api.DataScopeService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * EMI due-date change with maker-checker (Blueprint 5.1.6 DUE_DATE_CHANGE).
 *
 * <p>Rule: the next unraised instalment moves to the new EMI day - in the same month when that date is still ahead of
 * the business date, otherwise the month after. EMI and instalment count stay the same. Interest for the days the due
 * date moves (principal x ROI x days / 365, signed) is added to that first instalment, or taken off it when the date
 * moves earlier. Only a loan with no dues outstanding can change its due date.
 */
@Service
@RequiredArgsConstructor
public class DueDateChangeService {

    private static final String AUDIT = "LMS_SERVICING";
    private static final Set<String> ALLOWED = Set.of("ACTIVE", "RESTRUCTURED");

    private final LoanAccountApi loans;
    private final in.secureedge.lending.lms.charges.api.ChargeApi charges;
    private final BusinessDateService businessDate;
    private final DataScopeService dataScope;
    private final AuditApi audit;
    private final ServicingRequestJdbcRepository repository;

    /** Maker: request with a preview of the new first due date and instalment. */
    @Transactional
    public Map<String, Object> request(Long loanId, int newEmiDay, String reason, UserContext user) {
        LoanView l = visible(loanId, user);
        if (repository.openDueDateChangeExists(loanId)) {
            throw new BusinessException("SRV-113", "A due-date change is already pending for this loan");
        }
        DueDatePlan p = plan(l, newEmiDay);
        Long id = repository.insertDueDateChange(loanId, p, reason, user.userId());
        audit.record(AUDIT, loanId, "DUE_DATE_CHANGE_REQUESTED", Map.of("emiDay", p.oldEmiDay(), "nextDue", p.oldNextDue()),
                Map.of("requestId", id, "emiDay", newEmiDay, "nextDue", p.newNextDue(), "adjustment", p.interestAdjustment()));
        return repository.getDueDateChange(id);
    }

    /** Checker (not the maker): APPROVE re-plans on today's position and writes the new schedule version. */
    @Transactional
    public Map<String, Object> decide(Long loanId, Long requestId, String action, String remarks, UserContext user) {
        LoanView l = visible(loanId, user);
        Map<String, Object> r = repository.lockPendingDueDateChange(requestId, loanId)
                .orElseThrow(() -> new NotFoundException("SRV-404", "No pending due-date change " + requestId + " on this loan"));
        if (Objects.equals(((Number) r.get("requested_by")).longValue(), user.userId())) {
            throw new AccessDeniedBusinessException("SRV-114", "Maker-checker: the requester cannot decide the due-date change");
        }
        if ("REJECT".equals(action)) {
            repository.rejectDueDateChange(requestId, user.userId(), remarks);
            audit.record(AUDIT, loanId, "DUE_DATE_CHANGE_REJECTED", null, Map.of("requestId", requestId));
            return repository.getDueDateChange(requestId);
        }
        businessDate.requireOpen(); // the schedule cannot change while EOD holds the day
        loans.lockForUpdate(loanId);
        DueDatePlan p = plan(l, ((Number) r.get("new_emi_day")).intValue());
        LocalDate maturity = loans.changeDueDay(loanId, p.newEmiDay(), p.newNextDue(), p.interestAdjustment(),
                "DUE_DATE_CHANGE " + p.oldEmiDay() + " -> " + p.newEmiDay());
        repository.approveDueDateChange(requestId, p, maturity, user.userId(), remarks);
        // task 32: the due-date change fee from the product's schedule of charges, if any (once per request)
        List<Long> fees = charges.levyAt("DUE_DATE_CHANGE", loanId, l.productCode(), "DDC:" + requestId, l.emi(),
                businessDate.today());
        repository.insertModification(loanId, "DUE_DATE_CHANGE", businessDate.today(), p.interestAdjustment(), l.emi(), l.emi(),
                l.tenureMonths(), l.tenureMonths(), null, null, "DDC-" + requestId, user.userId());
        audit.record(AUDIT, loanId, "DUE_DATE_CHANGED", Map.of("emiDay", p.oldEmiDay(), "nextDue", p.oldNextDue()),
                Map.of("requestId", requestId, "emiDay", p.newEmiDay(), "nextDue", p.newNextDue(), "maturity", maturity,
                        "feeChargeIds", fees));
        Map<String, Object> out = new java.util.LinkedHashMap<>(repository.getDueDateChange(requestId));
        out.put("feeChargeIds", fees);
        return out;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(Long loanId, UserContext user) {
        visible(loanId, user);
        return repository.findDueDateChanges(loanId);
    }

    /** The change as it would execute on the business date. */
    private DueDatePlan plan(LoanView l, int newEmiDay) {
        if (!ALLOWED.contains(l.status())) {
            throw new BusinessException("SRV-111", "Due date can be changed only on a regular loan with no dues (status "
                    + l.status() + ")");
        }
        var b = loans.balances(l.id());
        if (b.principalDue().signum() > 0 || b.interestDue().signum() > 0 || b.chargesDue().signum() > 0) {
            throw new BusinessException("SRV-111", "Clear the dues before changing the due date");
        }
        var f = loans.facts(l.id());
        if (f.nextDueDate() == null || f.remainingInstallments() < 1) {
            throw new BusinessException("SRV-115", "No future instalment left to move");
        }
        if (newEmiDay == f.emiDay()) {
            throw new BusinessException("SRV-112", "The EMI day is already " + newEmiDay);
        }
        LocalDate today = businessDate.today();
        LocalDate next = f.nextDueDate().withDayOfMonth(Math.min(newEmiDay, f.nextDueDate().lengthOfMonth()));
        if (!next.isAfter(today)) {
            LocalDate m = next.plusMonths(1);
            next = m.withDayOfMonth(Math.min(newEmiDay, m.lengthOfMonth()));
        }
        long shift = ChronoUnit.DAYS.between(f.nextDueDate(), next);
        BigDecimal principal = b.principalOutstanding();
        BigDecimal adjustment = principal.multiply(l.roi()).multiply(BigDecimal.valueOf(shift))
                .divide(BigDecimal.valueOf(36500), 2, RoundingMode.HALF_UP);
        LocalDate m = next.plusMonths(f.remainingInstallments() - 1L);
        LocalDate maturity = m.withDayOfMonth(Math.min(newEmiDay, m.lengthOfMonth()));
        return new DueDatePlan(f.emiDay(), newEmiDay, f.nextDueDate(), next, shift, principal, adjustment,
                l.emi().add(adjustment), l.maturityDate(), maturity);
    }

    private LoanView visible(Long loanId, UserContext user) {
        LoanView l = loans.find(loanId).orElseThrow(() -> new NotFoundException("LMS-404", "Loan not found"));
        if (!dataScope.canAccessBranch(user, l.branchId())) {
            throw new NotFoundException("LMS-404", "Loan not found");
        }
        return l;
    }
}
