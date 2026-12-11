package in.secureedge.lending.lms.reporting.service;

import in.secureedge.lending.lms.reporting.repository.ReportJdbcRepository;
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
    private final ReportJdbcRepository reportJdbcRepository;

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
        Map<String, Object> m = baseModel(l);
        String template;
        String name = l.loanNo().replace('/', '-');
        switch (type) {
            case "SOA" -> {
                LocalDate f = from == null ? LocalDate.of(1900, 1, 1) : from;
                LocalDate t = to == null ? businessDate.today() : to;
                m.put("from", from);
                m.put("to", t);
                m.put("entries", reportJdbcRepository.findStatementLines(loanId, f, t));
                m.put("balances", loans.balances(loanId));
                template = "soa";
                name = "SOA-" + name + ".pdf";
            }
            case "INTEREST_CERTIFICATE" -> {
                int year = fy == null ? currentFinancialYearEnd() : fy;
                name = addInterestCertificate(m, loanId, year, name);
                template = "interest_certificate";
            }
            default -> throw new BusinessException("RPT-103", "Document type must be SOA or INTEREST_CERTIFICATE");
        }
        var doc = documents.generatePdf("LMS_LOAN", loanId, null, type, template, m, name);
        audit.record("LMS_LOAN", loanId, "DOCUMENT_" + type, null, Map.of("documentId", doc.id()));
        return documents.open(doc.id());
    }

    /**
     * Year-end batch (N6): renders and stores the interest certificate of one loan for the financial year ending 31 March
     * {@code fy}, unless it is already stored. No user or branch check: the job runs as the system.
     *
     * @return true when a certificate was created, false when one already existed
     */
    @Transactional
    public boolean issueInterestCertificate(Long loanId, int fy) {
        var l = loans.find(loanId).orElseThrow(() -> new NotFoundException("LMS-404", "Loan not found"));
        String prefix = certificatePrefix(fy);
        boolean exists = documents.list("LMS_LOAN", loanId).stream()
                .anyMatch(d -> "INTEREST_CERTIFICATE".equals(d.docType()) && d.fileName().startsWith(prefix));
        if (exists) {
            return false;
        }
        Map<String, Object> m = baseModel(l);
        String name = addInterestCertificate(m, loanId, fy, l.loanNo().replace('/', '-'));
        var doc = documents.generatePdf("LMS_LOAN", loanId, null, "INTEREST_CERTIFICATE", "interest_certificate", m, name);
        audit.record("LMS_LOAN", loanId, "DOCUMENT_INTEREST_CERTIFICATE", null, Map.of("documentId", doc.id(), "fy", fy));
        return true;
    }

    /** Loans that received interest in the financial year ending 31 March {@code fy} (closed loans included). */
    public java.util.List<Long> loansWithInterestPaid(int fy) {
        return reportJdbcRepository.findLoanIdsWithInterestPaid(LocalDate.of(fy - 1, 4, 1), LocalDate.of(fy, 3, 31));
    }

    private static String certificatePrefix(int fy) {
        return "Interest-Certificate-FY" + fy + "-";
    }

    private int currentFinancialYearEnd() {
        LocalDate today = businessDate.today();
        return today.getMonthValue() >= 4 ? today.getYear() + 1 : today.getYear();
    }

    private Map<String, Object> baseModel(in.secureedge.lending.lms.loanaccount.api.LoanAccountApi.LoanView l) {
        var c = customers.findById(l.customerId()).orElseThrow();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bankName", bankName);
        m.put("branch", masters.findBranch(l.branchId()).orElseThrow().name());
        m.put("loan", l);
        m.put("customerName", c.name());
        m.put("cif", c.cifNo());
        m.put("today", businessDate.today());
        m.put("fmt", new IndianFormat());
        return m;
    }

    /** Puts the certificate figures for the financial year into the model and returns the PDF file name. */
    private String addInterestCertificate(Map<String, Object> m, Long loanId, int year, String loanNameForFile) {
        LocalDate f = LocalDate.of(year - 1, 4, 1);
        LocalDate t = LocalDate.of(year, 3, 31);
        Map<String, Object> paid = reportJdbcRepository.sumRepaidPrincipalAndInterest(loanId, f, t);
        Map<String, Object> reversed = reportJdbcRepository.sumReversedPrincipalAndInterest(loanId, f, t);
        m.put("fyLabel", (year - 1) + "-" + String.valueOf(year).substring(2));
        m.put("from", f);
        m.put("to", t);
        m.put("principalPaid", ((BigDecimal) paid.get("principal")).subtract((BigDecimal) reversed.get("principal")));
        m.put("interestPaid", ((BigDecimal) paid.get("interest")).subtract((BigDecimal) reversed.get("interest")));
        return certificatePrefix(year) + loanNameForFile + ".pdf";
    }
}
