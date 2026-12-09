package in.secureedge.lending.lms.charges.service;

import in.secureedge.lending.lms.charges.api.ChargeApi;
import in.secureedge.lending.lms.charges.repository.ChargeRequestJdbcRepository;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi.LoanView;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.exception.AccessDeniedBusinessException;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.product.api.ProductApi;
import in.secureedge.lending.platform.security.api.DataScopeService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manual charges with maker-checker (task 32): services with no system trigger - copy of loan documents, mandate swap,
 * legal or valuation fee. The charge must be in the charge master with {@code manual_allowed} and configured on the
 * loan's product; the amount always comes from that configuration, never from the maker.
 */
@Service
@RequiredArgsConstructor
public class ManualChargeService {

    private static final String AUDIT = "LMS_CHARGE_REQUEST";
    private static final Set<String> SERVICED = Set.of("ACTIVE", "OVERDUE", "NPA", "RESTRUCTURED");

    private final ChargeApi charges;
    private final ChargeRequestJdbcRepository repository;
    private final LoanAccountApi loans;
    private final ProductApi products;
    private final BusinessDateService businessDate;
    private final DataScopeService dataScope;
    private final AuditApi audit;

    /** Charges staff may raise by hand on this loan, with what each would cost. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> available(Long loanId, UserContext user) {
        LoanView l = visible(loanId, user);
        return products.chargeCodesAt("MANUAL").stream().map(code -> products.chargeType(code).orElseThrow())
                .filter(ProductApi.ChargeTypeDto::manualAllowed)
                .flatMap(t -> charges.quote(l.productCode(), t.code(), BigDecimal.ZERO).stream().map(q -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("chargeCode", t.code());
                    m.put("name", t.name());
                    m.put("calcType", q.calcType());
                    m.put("amount", q.amount());
                    m.put("gst", q.gst());
                    m.put("needsBaseAmount", "PERCENT".equals(q.calcType()));
                    return m;
                })).toList();
    }

    @Transactional
    public Map<String, Object> request(Long loanId, String chargeCode, BigDecimal base, String reason, UserContext user) {
        LoanView l = visible(loanId, user);
        if (!SERVICED.contains(l.status())) {
            throw new BusinessException("CHG-106", "Charges can be raised only on a serviced loan (current: " + l.status() + ")");
        }
        var type = products.chargeType(chargeCode).filter(ProductApi.ChargeTypeDto::active)
                .filter(ProductApi.ChargeTypeDto::manualAllowed)
                .orElseThrow(() -> new BusinessException("CHG-101", chargeCode + " is not a charge staff can raise by hand"));
        var quote = charges.quote(l.productCode(), type.code(), base).orElseThrow(() -> new BusinessException("CHG-102",
                type.code() + " is not configured for product " + l.productCode()));
        if ("PERCENT".equals(quote.calcType()) && (base == null || base.signum() <= 0)) {
            throw new BusinessException("CHG-103", type.code() + " is a percentage: baseAmount is required");
        }
        if (repository.openRequestExists(loanId, type.code())) {
            throw new BusinessException("CHG-104", "A " + type.code() + " request is already pending on this loan");
        }
        Long id = repository.insertRequest(loanId, type.code(), base, quote.amount(), quote.gst(), reason, user.userId());
        audit.record(AUDIT, id, "REQUESTED", null, Map.of("loanId", loanId, "code", type.code(), "amount", quote.amount(),
                "gst", quote.gst(), "reason", reason));
        return repository.getRequest(id);
    }

    /** Checker (not the maker): APPROVE levies the charge on the loan (ledger CHARGE + GL); REJECT closes the request. */
    @Transactional
    public Map<String, Object> decide(Long loanId, Long requestId, String action, String remarks, UserContext user) {
        LoanView l = visible(loanId, user);
        Map<String, Object> r = repository.lockPendingRequest(requestId, loanId)
                .orElseThrow(() -> new NotFoundException("CHG-404", "No pending charge request " + requestId + " on this loan"));
        if (Objects.equals(((Number) r.get("requested_by")).longValue(), user.userId())) {
            throw new AccessDeniedBusinessException("CHG-105", "Maker-checker: the requester cannot decide the charge");
        }
        String code = (String) r.get("charge_code");
        if ("REJECT".equals(action)) {
            repository.decideRequest(requestId, "REJECTED", user.userId(), remarks, null);
            audit.record(AUDIT, requestId, "REJECTED", null, Map.of("loanId", loanId, "code", code));
            return repository.getRequest(requestId);
        }
        businessDate.requireOpen();
        loans.lockForUpdate(loanId);
        LocalDate today = businessDate.today();
        BigDecimal base = (BigDecimal) r.get("base_amount");
        Long chargeId = charges.levy(loanId, l.productCode(), code, "MAN:" + requestId, base == null ? BigDecimal.ZERO : base,
                today).orElseThrow(() -> new BusinessException("CHG-102", code + " is no longer configured for product "
                        + l.productCode() + " - reject this request"));
        repository.decideRequest(requestId, "APPROVED", user.userId(), remarks, chargeId);
        audit.record(AUDIT, requestId, "APPROVED", null, Map.of("loanId", loanId, "code", code, "chargeId", chargeId));
        return repository.getRequest(requestId);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(Long loanId, UserContext user) {
        visible(loanId, user);
        return repository.findRequests(loanId);
    }

    private LoanView visible(Long loanId, UserContext user) {
        LoanView l = loans.find(loanId).orElseThrow(() -> new NotFoundException("LMS-404", "Loan not found"));
        if (!dataScope.canAccessBranch(user, l.branchId())) {
            throw new NotFoundException("LMS-404", "Loan not found");
        }
        return l;
    }
}
