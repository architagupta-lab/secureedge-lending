package in.secureedge.lending.lms.reporting.service;

import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.finance.IndianFormat;
import in.secureedge.lending.platform.customer.api.CustomerApi;
import in.secureedge.lending.platform.document.api.DocumentApi;
import in.secureedge.lending.platform.masters.api.MastersApi;
import in.secureedge.lending.platform.security.api.DataScopeService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Statement of account and interest certificate PDFs (Blueprint 9.3 /documents/{type}, 13.2 customer documents). */
@Service
@RequiredArgsConstructor
public class CustomerDocumentService {

    private final LoanAccountApi loans;
    private final CustomerApi customers;
    private final MastersApi masters;
    private final DocumentApi documents;
    private final BusinessDateService businessDate;
    private final DataScopeService dataScope;
    private final AuditApi audit;
    private final JdbcTemplate jdbc;

    @Value("${secureedge.bank.name:SecureEdge Demo Bank}")
    private String bankName;

    @Transactional
    public DocumentApi.DocumentContent generate(Long loanId, String type, LocalDate from, LocalDate to, Integer fy, UserContext user) {
        var l = loans.find(loanId).orElseThrow(() -> new NotFoundException("LMS-404", "Loan not found"));
        if (!dataScope.canAccessBranch(user, l.branchId())) {
            throw new NotFoundException("LMS-404", "Loan not found");
        }
        if ("NOC".equals(type)) {
            throw new BusinessException("RPT-103", "The NOC is issued at closure - download it from /noc");
        }
        var c = customers.findById(l.customerId()).orElseThrow();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bankName", bankName);
        m.put("branch", masters.findBranch(l.branchId()).orElseThrow().name());
        m.put("loan", l);
        m.put("customerName", c.name());
        m.put("cif", c.cifNo());
        m.put("today", businessDate.today());
        m.put("fmt", new IndianFormat());
        String template;
        String name = l.loanNo().replace('/', '-');
        switch (type) {
            case "SOA" -> {
                LocalDate f = from == null ? LocalDate.of(1900, 1, 1) : from;
                LocalDate t = to == null ? businessDate.today() : to;
                m.put("from", from);
                m.put("to", t);
                m.put("entries", jdbc.queryForList("""
                        select value_date, txn_type, component, dr_cr, amount, ref_no from lms_ledger_entry
                        where loan_account_id = ? and value_date between ? and ? order by value_date, id""", loanId, f, t));
                m.put("balances", loans.balances(loanId));
                template = "soa";
                name = "SOA-" + name + ".pdf";
            }
            case "INTEREST_CERTIFICATE" -> {
                int year = fy == null ? (businessDate.today().getMonthValue() >= 4 ? businessDate.today().getYear() + 1
                        : businessDate.today().getYear()) : fy;
                LocalDate f = LocalDate.of(year - 1, 4, 1);
                LocalDate t = LocalDate.of(year, 3, 31);
                Map<String, Object> paid = jdbc.queryForMap("""
                        select coalesce(sum(amount) filter (where component = 'PRINCIPAL'), 0) as principal,
                               coalesce(sum(amount) filter (where component = 'INTEREST'), 0) as interest
                        from lms_ledger_entry where loan_account_id = ? and dr_cr = 'CR' and txn_type in ('RECEIPT','PREPAYMENT')
                        and value_date between ? and ?""", loanId, f, t);
                Map<String, Object> reversed = jdbc.queryForMap("""
                        select coalesce(sum(amount) filter (where component = 'PRINCIPAL'), 0) as principal,
                               coalesce(sum(amount) filter (where component = 'INTEREST'), 0) as interest
                        from lms_ledger_entry where loan_account_id = ? and txn_type = 'REVERSAL' and value_date between ? and ?""",
                        loanId, f, t);
                m.put("fyLabel", (year - 1) + "-" + String.valueOf(year).substring(2));
                m.put("from", f);
                m.put("to", t);
                m.put("principalPaid", ((BigDecimal) paid.get("principal")).subtract((BigDecimal) reversed.get("principal")));
                m.put("interestPaid", ((BigDecimal) paid.get("interest")).subtract((BigDecimal) reversed.get("interest")));
                template = "interest_certificate";
                name = "Interest-Certificate-FY" + year + "-" + name + ".pdf";
            }
            default -> throw new BusinessException("RPT-103", "Document type must be SOA or INTEREST_CERTIFICATE");
        }
        var doc = documents.generatePdf("LMS_LOAN", loanId, null, type, template, m, name);
        audit.record("LMS_LOAN", loanId, "DOCUMENT_" + type, null, Map.of("documentId", doc.id()));
        return documents.open(doc.id());
    }
}
