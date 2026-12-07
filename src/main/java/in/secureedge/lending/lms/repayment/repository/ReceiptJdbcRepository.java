package in.secureedge.lending.lms.repayment.repository;

import in.secureedge.lending.platform.common.finance.Appropriation;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of ReceiptService: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class ReceiptJdbcRepository {

    private final JdbcTemplate jdbc;

    public Long nextReceiptNumber() {
        return jdbc.queryForObject("select nextval('lms_receipt_seq')", Long.class);
    }

    public int insertReceiptAllocation(Long id, String component, Integer installmentNo, Long chargeId, String bucket, BigDecimal amount) {
        return jdbc.update("""
                    insert into lms_receipt_allocation (receipt_id, component, installment_no, charge_id, bucket, amount)
                    values (?, ?, ?, ?, ?, ?)""", id, component, installmentNo, chargeId, bucket, amount);
    }

    public List<Map<String, Object>> findReceiptsByLoanAccountId(Long loanId) {
        return jdbc.queryForList("""
                select r.id, r.receipt_no, r.mode, r.amount, r.value_date, r.external_ref, r.status, r.created_at,
                       v.status as reversal_status, v.reason as reversal_reason
                from lms_receipt r left join lms_receipt_reversal v on v.receipt_id = r.id
                where r.loan_account_id = ? order by r.id desc""", loanId);
    }

    public int upsertReversalRequest(Long receiptId, String reason, Long userId) {
        return jdbc.update("""
                insert into lms_receipt_reversal (receipt_id, reason, requested_by, requested_at, status)
                values (?, ?, ?, now(), 'REQUESTED') on conflict (receipt_id) do nothing""", receiptId, reason, userId);
    }

    public Long findPendingReversalRequester(Long receiptId) {
        return jdbc.query("select requested_by from lms_receipt_reversal where receipt_id = ? and status = 'REQUESTED'",
                rs -> rs.next() ? rs.getLong(1) : null, receiptId);
    }

    public BigDecimal sumGlCreditsByTxnRef(String txnRef) {
        return jdbc.queryForObject("""
                select coalesce(sum(amount), 0) from acc_gl_entry where txn_ref = ? and dr_cr = 'CR'""", BigDecimal.class, txnRef);
    }

    public int markReversalApproved(Long approver, Long id) {
        return jdbc.update("update lms_receipt_reversal set status = 'APPROVED', approved_by = ?, approved_at = now() where receipt_id = ?", approver, id);
    }

    public List<Appropriation.Allocation> findAllocations(Long receiptId) {
        return jdbc.query("""
                select component, coalesce(installment_no::bigint, charge_id), amount, bucket from lms_receipt_allocation
                where receipt_id = ? order by id""", (rs, i) -> new Appropriation.Allocation(rs.getString(1), rs.getObject(2) == null ? null : rs.getLong(2),
                        rs.getBigDecimal(3), rs.getString(4)), receiptId);
    }
}
