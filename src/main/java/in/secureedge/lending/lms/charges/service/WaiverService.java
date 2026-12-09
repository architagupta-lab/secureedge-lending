package in.secureedge.lending.lms.charges.service;

import in.secureedge.lending.lms.charges.model.Charge;
import in.secureedge.lending.lms.charges.repository.ChargeRepository;
import in.secureedge.lending.lms.charges.repository.WaiverJdbcRepository;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi.LoanView;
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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Charge waiver with maker-checker (Blueprint 5.1, 8.3 lms_waiver, 9.3). The maker requests a waiver of part or all of
 * one open charge; a checker (not the maker) approves or rejects it. On approval the charge outstanding falls, the
 * ledger gets a WAIVER CHARGE credit and the levy's GL is reversed in proportion (charge income and GST payable).
 * Waivers apply to charges only - principal and interest are never waived here.
 */
@Service
@RequiredArgsConstructor
public class WaiverService {

    private static final String AUDIT = "LMS_WAIVER";
    private static final Set<String> SERVICED = Set.of("ACTIVE", "OVERDUE", "NPA", "RESTRUCTURED");

    private final ChargeRepository charges;
    private final WaiverJdbcRepository waivers;
    private final LoanAccountApi loans;
    private final BusinessDateService businessDate;
    private final DataScopeService dataScope;
    private final AuditApi audit;

    @Transactional(readOnly = true)
    public List<Map<String, Object>> charges(Long loanId, UserContext user) {
        visible(loanId, user);
        return waivers.charges(loanId);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> waivers(Long loanId, UserContext user) {
        visible(loanId, user);
        return waivers.findByLoan(loanId);
    }

    /** Maker: request a waiver of {@code amount} (null = the whole outstanding) on one open charge. */
    @Transactional
    public Map<String, Object> request(Long loanId, Long chargeId, BigDecimal amount, String reason, UserContext user) {
        LoanView l = visible(loanId, user);
        if (!SERVICED.contains(l.status())) {
            throw new BusinessException("WVR-101", "Charges can be waived only on a serviced loan (current: " + l.status() + ")");
        }
        Charge c = charges.findById(chargeId).filter(x -> x.getLoanAccountId().equals(loanId))
                .orElseThrow(() -> new NotFoundException("WVR-404", "Charge not found on this loan"));
        BigDecimal outstanding = c.outstanding();
        if (!"DUE".equals(c.getStatus()) || outstanding.signum() <= 0) {
            throw new BusinessException("WVR-102", "Charge " + chargeId + " has nothing outstanding (status " + c.getStatus() + ")");
        }
        BigDecimal waive = amount == null ? outstanding : amount.setScale(2, RoundingMode.HALF_UP);
        if (waive.signum() <= 0 || waive.compareTo(outstanding) > 0) {
            throw new BusinessException("WVR-103", "Waiver must be more than 0 and at most the outstanding "
                    + outstanding.toPlainString());
        }
        if (waivers.openRequestExists(chargeId)) {
            throw new BusinessException("WVR-104", "A waiver request is already pending for charge " + chargeId);
        }
        BigDecimal gstPart = gstPart(c, waive);
        Long id = waivers.insert(loanId, chargeId, waive, gstPart, reason, user.userId());
        audit.record(AUDIT, id, "REQUESTED", null, Map.of("loanId", loanId, "chargeId", chargeId, "code", c.getChargeCode(),
                "amount", waive, "reason", reason));
        return waivers.get(id);
    }

    /** Checker: APPROVE posts the waiver; REJECT closes the request. The maker can never decide their own request. */
    @Transactional
    public Map<String, Object> decide(Long loanId, Long waiverId, String action, String remarks, UserContext user) {
        visible(loanId, user);
        Map<String, Object> w = waivers.lockPending(waiverId, loanId)
                .orElseThrow(() -> new NotFoundException("WVR-404", "No pending waiver request " + waiverId + " on this loan"));
        if (Objects.equals(((Number) w.get("requested_by")).longValue(), user.userId())) {
            throw new AccessDeniedBusinessException("WVR-105", "Maker-checker: the requester cannot decide the waiver");
        }
        if ("REJECT".equals(action)) {
            waivers.decide(waiverId, "REJECTED", user.userId(), remarks, null);
            audit.record(AUDIT, waiverId, "REJECTED", null, Map.of("loanId", loanId, "remarks", String.valueOf(remarks)));
            return waivers.get(waiverId);
        }
        businessDate.requireOpen(); // no money postings while EOD holds the day
        LocalDate today = businessDate.today();
        loans.lockForUpdate(loanId);
        Long chargeId = ((Number) w.get("charge_id")).longValue();
        Charge c = charges.findById(chargeId).orElseThrow();
        BigDecimal amount = (BigDecimal) w.get("amount");
        if (amount.compareTo(c.outstanding()) > 0) {
            // paid in part since the request: the waiver cannot exceed what is still owed
            throw new BusinessException("WVR-106", "Charge outstanding is now " + c.outstanding().toPlainString()
                    + " - reject this request and raise a new one");
        }
        BigDecimal gst = gstPart(c, amount);
        c.waive(amount);
        loans.bookWaiver(loanId, String.valueOf(waiverId), c.getChargeCode(), amount.subtract(gst), gst, today);
        waivers.decide(waiverId, "APPROVED", user.userId(), remarks, today);
        audit.record(AUDIT, waiverId, "APPROVED", Map.of("outstanding", c.outstanding().add(amount)),
                Map.of("loanId", loanId, "chargeId", chargeId, "amount", amount, "outstanding", c.outstanding()));
        return waivers.get(waiverId);
    }

    /** GST share of a waiver, in the charge's own amount : GST ratio. */
    private static BigDecimal gstPart(Charge c, BigDecimal waive) {
        BigDecimal total = c.getAmount().add(c.getGst());
        if (c.getGst().signum() == 0 || total.signum() == 0) {
            return BigDecimal.ZERO;
        }
        return waive.multiply(c.getGst()).divide(total, 2, RoundingMode.HALF_UP);
    }

    private LoanView visible(Long loanId, UserContext user) {
        LoanView l = loans.find(loanId).orElseThrow(() -> new NotFoundException("LMS-404", "Loan not found"));
        if (!dataScope.canAccessBranch(user, l.branchId())) {
            throw new NotFoundException("LMS-404", "Loan not found");
        }
        return l;
    }
}
