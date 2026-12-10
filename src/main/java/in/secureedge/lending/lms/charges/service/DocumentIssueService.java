package in.secureedge.lending.lms.charges.service;

import in.secureedge.lending.lms.charges.api.ChargeApi;
import in.secureedge.lending.lms.charges.repository.ChargeRequestJdbcRepository;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi.LoanView;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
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
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Document copies issued to the customer (task 32): NOC, statement of account, interest certificate, repayment schedule.
 * Each issue is recorded; copies within the charge master's free quota for the financial year (April - March) are free,
 * later ones levy the document charge configured on the product. A closed loan cannot carry a charge, so there the fee is
 * shown as "collect at the counter" and nothing is posted to the loan.
 */
@Service
@RequiredArgsConstructor
public class DocumentIssueService {

    private static final String AUDIT = "LMS_DOCUMENT_ISSUE";
    private static final Set<String> SERVICED = Set.of("ACTIVE", "OVERDUE", "NPA", "RESTRUCTURED");

    private final ChargeApi charges;
    private final ChargeRequestJdbcRepository repository;
    private final LoanAccountApi loans;
    private final ProductApi products;
    private final BusinessDateService businessDate;
    private final DataScopeService dataScope;
    private final AuditApi audit;

    @Transactional
    public Map<String, Object> issue(Long loanId, String documentType, String remarks, UserContext user) {
        LoanView l = visible(loanId, user);
        boolean closed = "CLOSED".equals(l.status());
        if ("NOC".equals(documentType) && !closed) {
            throw new BusinessException("DOC-102", "An NOC is issued only for a closed loan (current: " + l.status() + ")");
        }
        if (!closed && !SERVICED.contains(l.status())) {
            throw new BusinessException("DOC-101", "Documents cannot be issued for a " + l.status() + " loan");
        }
        businessDate.requireOpen();
        loans.lockForUpdate(loanId); // copy numbers are counted under the loan lock
        LocalDate today = businessDate.today();
        String fy = financialYear(today);
        int copyNo = repository.countIssued(loanId, documentType, fy) + 1;
        var type = products.chargeTypeForDocument(documentType);
        var quote = type.flatMap(t -> charges.quote(l.productCode(), t.code(), BigDecimal.ZERO));
        boolean free = type.isEmpty() || quote.isEmpty() || copyNo <= (type.get().freePerYear() == null ? 0 : type.get().freePerYear());
        BigDecimal fee = free ? BigDecimal.ZERO : quote.get().total();
        String code = type.map(ProductApi.ChargeTypeDto::code).orElse(null);
        Long id = repository.insertIssue(loanId, documentType, fy, copyNo, free, free ? null : code, fee, !free && closed, remarks,
                user.userId(), today);
        Long chargeId = null;
        if (!free && !closed) {
            chargeId = charges.levy(loanId, l.productCode(), code, "DOC:" + id, BigDecimal.ZERO, today).orElse(null);
            repository.linkIssueCharge(id, chargeId);
        }
        audit.record(AUDIT, id, "ISSUED", null, Map.of("loanId", loanId, "document", documentType, "fy", fy, "copy", copyNo,
                "free", free, "fee", fee));
        Map<String, Object> out = new LinkedHashMap<>(repository.getIssue(id));
        out.put("freePerYear", type.map(ProductApi.ChargeTypeDto::freePerYear).orElse(null));
        out.put("downloadPath", downloadPath(loanId, documentType, fy));
        return out;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(Long loanId, UserContext user) {
        visible(loanId, user);
        return repository.findIssues(loanId);
    }

    /** "2027-28" for any date from 1 April 2027 to 31 March 2028. */
    static String financialYear(LocalDate d) {
        int start = d.getMonthValue() >= 4 ? d.getYear() : d.getYear() - 1;
        return start + "-" + String.format("%02d", (start + 1) % 100);
    }

    private static String downloadPath(Long loanId, String documentType, String fy) {
        String base = "/api/v1/lms/loan-accounts/" + loanId;
        return switch (documentType) {
            case "NOC" -> base + "/noc";
            case "SOA" -> base + "/documents/SOA";
            case "INTEREST_CERTIFICATE" -> base + "/documents/INTEREST_CERTIFICATE?fy=" + (Integer.parseInt(fy.substring(0, 4)) + 1);
            default -> base + "/schedule";
        };
    }

    private LoanView visible(Long loanId, UserContext user) {
        LoanView l = loans.find(loanId).orElseThrow(() -> new NotFoundException("LMS-404", "Loan not found"));
        if (!dataScope.canAccessBranch(user, l.branchId())) {
            throw new NotFoundException("LMS-404", "Loan not found");
        }
        return l;
    }
}
