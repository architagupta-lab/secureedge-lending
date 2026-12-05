package in.secureedge.lending.lms.servicing.repository;

import in.secureedge.lending.platform.common.finance.ForeclosureCalculator;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL for foreclosure quotes, restructure requests and loan modifications (lms_foreclosure_quote,
 * lms_restructure_request, lms_modification). Moved out of ServicingService unchanged: same statements,
 * same parameters, same result maps (the API returns these rows as they are).
 */
@Repository
@RequiredArgsConstructor
public class ServicingJdbcRepository {

    private final JdbcTemplate jdbc;

    // ------------------------------------------------------------------ foreclosure quote

    public Long insertForeclosureQuote(Long loanId, LocalDate today, ForeclosureCalculator.Quote q, Long createdBy) {
        return jdbc.queryForObject("""
                insert into lms_foreclosure_quote (loan_account_id, quote_date, principal, dues, charges, interest_days,
                  broken_interest, foreclosure_charge, foreclosure_gst, excess, total, charge_waived, status, created_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'ISSUED', ?) returning id""", Long.class, loanId, today,
                q.principal(), q.dues(), q.charges(), q.interestDays(), q.brokenInterest(), q.foreclosureCharge(),
                q.foreclosureGst(), q.excess(), q.total(), q.chargeWaivedByRegulation(), createdBy);
    }

    public Optional<Map<String, Object>> findQuote(Long id) {
        return jdbc.queryForList("select * from lms_foreclosure_quote where id = ?", id).stream().findFirst();
    }

    public void markQuoteUsed(Long quoteId, Long receiptId) {
        jdbc.update("update lms_foreclosure_quote set status = 'USED', receipt_id = ? where id = ?", receiptId, quoteId);
    }

    // ------------------------------------------------------------------ loan modifications

    public void insertForeclosureModification(Long loanId, LocalDate today, BigDecimal amount, BigDecimal oldEmi,
            int oldTenure, String reference, Long createdBy) {
        jdbc.update("""
                insert into lms_modification (loan_account_id, type, effective_date, amount, old_emi, new_emi, old_tenure,
                  new_tenure, reference, created_by) values (?, 'FORECLOSURE', ?, ?, ?, null, ?, null, ?, ?)""",
                loanId, today, amount, oldEmi, oldTenure, reference, createdBy);
    }

    public void insertModification(Long loanId, String type, LocalDate today, BigDecimal amount, BigDecimal oldEmi,
            BigDecimal newEmi, int oldTenure, int newTenure, String reference, Long createdBy) {
        jdbc.update("""
                insert into lms_modification (loan_account_id, type, effective_date, amount, old_emi, new_emi, old_tenure,
                  new_tenure, reference, created_by) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", loanId,
                type, today, amount, oldEmi, newEmi, oldTenure, newTenure, reference, createdBy);
    }

    public void insertRestructureModification(Long loanId, LocalDate today, Object amount, BigDecimal oldEmi,
            BigDecimal newEmi, int oldTenure, int newTenure, String reference, Long createdBy) {
        jdbc.update("""
                insert into lms_modification (loan_account_id, type, effective_date, amount, old_emi, new_emi, old_tenure,
                  new_tenure, reference, created_by) values (?, 'RESTRUCTURE', ?, ?, ?, ?, ?, ?, ?, ?)""",
                loanId, today, amount, oldEmi, newEmi, oldTenure, newTenure, reference, createdBy);
    }

    public List<Map<String, Object>> findModifications(Long loanId) {
        return jdbc.queryForList("select * from lms_modification where loan_account_id = ? order by id desc", loanId);
    }

    // ------------------------------------------------------------------ restructure requests

    public Long insertRestructureRequest(Long loanId, BigDecimal roi, int amortising, int interestOnly, String reason,
            BigDecimal principalAfter, BigDecimal previewEmi, Long requestedBy) {
        return jdbc.queryForObject("""
                insert into lms_restructure_request (loan_account_id, roi, amortising_installments, interest_only_months, reason,
                  principal_after, preview_emi, requested_by, requested_at, status)
                values (?, ?, ?, ?, ?, ?, ?, ?, now(), 'REQUESTED') returning id""", Long.class, loanId, roi, amortising,
                interestOnly, reason, principalAfter, previewEmi, requestedBy);
    }

    public Map<String, Object> getRestructureRequest(Long id) {
        return jdbc.queryForMap("select * from lms_restructure_request where id = ?", id);
    }

    public Optional<Map<String, Object>> findPendingRestructureRequest(Long requestId, Long loanId) {
        return jdbc.queryForList("""
                select * from lms_restructure_request where id = ? and loan_account_id = ? and status = 'REQUESTED'""",
                requestId, loanId).stream().findFirst();
    }

    public void approveRestructureRequest(Long requestId, Long approvedBy) {
        jdbc.update("update lms_restructure_request set status = 'APPROVED', approved_by = ?, approved_at = now() where id = ?",
                approvedBy, requestId);
    }

    public List<Map<String, Object>> findRestructureRequests(Long loanId) {
        return jdbc.queryForList("select * from lms_restructure_request where loan_account_id = ? order by id desc", loanId);
    }
}
