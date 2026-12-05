package in.secureedge.lending.lms.repayment.service;

import in.secureedge.lending.lms.charges.api.ChargeApi;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi.Booking;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi.LoanView;
import in.secureedge.lending.lms.repayment.model.Receipt;
import in.secureedge.lending.lms.repayment.repository.ReceiptRepository;
import in.secureedge.lending.platform.accounting.api.AccountingApi;
import in.secureedge.lending.platform.accounting.api.AccountingApi.Line;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.finance.Appropriation;
import in.secureedge.lending.platform.masters.api.MastersApi;
import in.secureedge.lending.platform.security.api.DataScopeService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Posts a receipt: appropriation -> receipt + allocations -> ledger -> GL. */
@Service
@RequiredArgsConstructor
public class ReceiptService implements in.secureedge.lending.lms.repayment.api.RepaymentApi {

    private static final String AUDIT = "LMS_RECEIPT";

    private final ReceiptRepository receipts;
    private final LoanAccountApi loans;
    private final ChargeApi charges;
    private final AccountingApi accounting;
    private final MastersApi masters;
    private final BusinessDateService businessDate;
    private final DataScopeService dataScope;
    private final AuditApi audit;
    private final JdbcTemplate jdbc;

    public record Posted(Receipt receipt, List<Appropriation.Allocation> allocations, boolean replay) {
    }

    @Override
    @Transactional
    public PostedReceipt receive(Long loanId, BigDecimal amount, String mode, LocalDate valueDate, String externalRef,
            String idempotencyKey, UserContext user) {
        Posted p = post(loanId, amount, mode, valueDate, externalRef, idempotencyKey, user);
        return new PostedReceipt(p.receipt().getId(), p.receipt().getReceiptNo(), p.replay(),
                sum(p.allocations(), "EXCESS"));
    }

    @Transactional
    public Posted post(Long loanId, BigDecimal amount, String mode, LocalDate valueDate, String externalRef,
            String idempotencyKey, UserContext user) {
        var replay = receipts.findByIdempotencyKey(idempotencyKey);
        if (replay.isPresent()) {
            return new Posted(replay.get(), allocations(replay.get().getId()), true);
        }
        businessDate.requireOpen(); // no money postings while EOD holds the day
        LoanView loan = loans.lockForUpdate(loanId); // serialises parallel receipts on the same loan
        if (!dataScope.canAccessBranch(user, loan.branchId())) {
            throw new NotFoundException("LMS-404", "Loan not found");
        }
        if (!Set.of("ACTIVE", "OVERDUE", "NPA", "RESTRUCTURED", "PARTIALLY_DISBURSED", "WRITTEN_OFF").contains(loan.status())) {
            throw new BusinessException("RCP-101", "Receipts cannot be posted to a " + loan.status() + " loan");
        }
        LocalDate today = businessDate.today();
        LocalDate vd = valueDate == null ? today : valueDate;
        if (vd.isAfter(today)) {
            throw new BusinessException("RCP-102", "Value date cannot be after the business date " + today);
        }
        if (externalRef != null && receipts.existsByModeAndExternalRef(mode, externalRef)) {
            throw new BusinessException("RCP-103", "This " + mode + " reference was already posted (duplicate)");
        }
        boolean recovery = "WRITTEN_OFF".equals(loan.status());
        List<Appropriation.Due> dues = recovery ? List.of() : loans.openDues(loanId).stream()
                .map(d -> new Appropriation.Due(d.installmentNo(), d.dueDate(), d.interestOutstanding(), d.principalOutstanding()))
                .toList();
        List<Appropriation.ChargeDue> chargeDues = recovery ? List.of() : charges.open(loanId).stream()
                .map(c -> new Appropriation.ChargeDue(c.id(), c.leviedOn(), c.outstanding())).toList();
        // written-off loan: the whole receipt is a recovery of a written-off debt (no ledger balance left)
        List<Appropriation.Allocation> alloc = recovery
                ? List.of(new Appropriation.Allocation("RECOVERY", null, amount, "RECOVERY"))
                : Appropriation.allocate(amount, vd, dues, chargeDues);

        String branch = masters.findBranch(loan.branchId()).orElseThrow().code();
        long seq = jdbc.queryForObject("select nextval('lms_receipt_seq')", Long.class);
        Receipt r = receipts.save(new Receipt("RCP/%s/%d/%07d".formatted(branch, today.getYear(), seq), loanId, mode, amount,
                vd, externalRef, idempotencyKey, user.userId()));
        List<Booking> bookings = new ArrayList<>();
        for (var a : alloc) {
            boolean charge = "CHARGE".equals(a.component());
            jdbc.update("""
                    insert into lms_receipt_allocation (receipt_id, component, installment_no, charge_id, bucket, amount)
                    values (?, ?, ?, ?, ?, ?)""", r.getId(), a.component(),
                    charge || a.ref() == null ? null : a.ref().intValue(), charge ? a.ref() : null, a.bucket(), a.amount());
            if (charge) {
                charges.pay(a.ref(), a.amount());
            }
            if (!"RECOVERY".equals(a.component())) {
                bookings.add(new Booking(a.component(), "EXCESS".equals(a.component()) || "CHARGE".equals(a.component())
                        ? null : a.ref().intValue(), a.amount()));
            }
        }
        if (!bookings.isEmpty()) {
            loans.bookAllocations(loanId, r.getReceiptNo(), vd, bookings);
        }
        accounting.post("RCP-" + r.getReceiptNo(), loan.branchId(), vd, List.of(
                Line.dr("COLLECTION_CLEARING", amount),
                Line.cr("INTEREST_RECEIVABLE", sum(alloc, "INTEREST")),
                Line.cr("LOAN_PRINCIPAL", sum(alloc, "PRINCIPAL")),
                Line.cr("CHARGE_RECEIVABLE", sum(alloc, "CHARGE")),
                Line.cr("EXCESS_PAYABLE", sum(alloc, "EXCESS")),
                Line.cr("BAD_DEBT_RECOVERED", sum(alloc, "RECOVERY"))));
        BigDecimal interestCollected = sum(alloc, "INTEREST");
        if (in.secureedge.lending.platform.common.finance.AssetClassifier.isNpaClass(loan.assetClass())
                && interestCollected.signum() > 0) {
            // NPA: interest is recognised as income only when collected (cash basis)
            accounting.post("NPAINC-" + r.getReceiptNo(), loan.branchId(), vd, List.of(
                    Line.dr("INTEREST_SUSPENSE", interestCollected), Line.cr("INTEREST_INCOME", interestCollected)));
        }
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("receiptNo", r.getReceiptNo());
        v.put("loanNo", loan.loanNo());
        v.put("amount", amount);
        v.put("mode", mode);
        v.put("valueDate", vd);
        v.put("allocation", alloc.stream().map(a -> a.bucket() + ":" + a.component() + "=" + a.amount()).toList());
        audit.record(AUDIT, r.getId(), "POSTED", null, v);
        return new Posted(r, alloc, false);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(Long loanId) {
        return jdbc.queryForList("""
                select r.id, r.receipt_no, r.mode, r.amount, r.value_date, r.external_ref, r.status, r.created_at,
                       v.status as reversal_status, v.reason as reversal_reason
                from lms_receipt r left join lms_receipt_reversal v on v.receipt_id = r.id
                where r.loan_account_id = ? order by r.id desc""", loanId);
    }

    // ------------------------------------------------------------------ reversal (maker-checker)

    @Transactional
    public void requestReversal(Long loanId, Long receiptId, String reason, UserContext user) {
        businessDate.requireOpen();
        Receipt r = receipt(loanId, receiptId, user);
        if (!"SUCCESS".equals(r.getStatus())) {
            throw new BusinessException("RCP-104", "Only a successful receipt can be reversed");
        }
        int n = jdbc.update("""
                insert into lms_receipt_reversal (receipt_id, reason, requested_by, requested_at, status)
                values (?, ?, ?, now(), 'REQUESTED') on conflict (receipt_id) do nothing""", receiptId, reason, user.userId());
        if (n == 0) {
            throw new BusinessException("RCP-105", "A reversal was already requested for this receipt");
        }
        audit.record(AUDIT, receiptId, "REVERSAL_REQUESTED", null, Map.of("reason", reason));
    }

    /** Checker approves: ledger REVERSAL entries, instalment / charge paid amounts restored, GL reversed. */
    @Transactional
    public void approveReversal(Long loanId, Long receiptId, UserContext user) {
        businessDate.requireOpen();
        Receipt r = receipt(loanId, receiptId, user);
        Long maker = jdbc.query("select requested_by from lms_receipt_reversal where receipt_id = ? and status = 'REQUESTED'",
                rs -> rs.next() ? rs.getLong(1) : null, receiptId);
        if (maker == null) {
            throw new BusinessException("RCP-106", "No pending reversal request for this receipt");
        }
        if (maker.equals(user.userId())) {
            throw new in.secureedge.lending.platform.common.exception.AccessDeniedBusinessException("RCP-107",
                    "Maker-checker: the requester cannot approve the reversal");
        }
        reverse(loanId, r, user.userId());
    }

    private void reverse(Long loanId, Receipt r, Long approver) {
        LoanView loan = loans.lockForUpdate(loanId);
        List<Appropriation.Allocation> alloc = allocations(r.getId());
        List<Booking> bookings = new ArrayList<>();
        for (var a : alloc) {
            if ("RECOVERY".equals(a.component())) {
                continue;
            }
            boolean perInstalment = "INTEREST".equals(a.component()) || "PRINCIPAL".equals(a.component());
            bookings.add(new Booking(a.component(), perInstalment ? a.ref().intValue() : null, a.amount()));
            if ("CHARGE".equals(a.component())) {
                charges.unpay(a.ref(), a.amount());
            }
        }
        if (!bookings.isEmpty()) {
            loans.reverseAllocations(loanId, r.getReceiptNo(), r.getValueDate(), bookings);
        }
        accounting.post("REV-" + r.getReceiptNo(), loan.branchId(), businessDate.today(), List.of(
                Line.cr("COLLECTION_CLEARING", r.getAmount()),
                Line.dr("INTEREST_RECEIVABLE", sum(alloc, "INTEREST")),
                Line.dr("LOAN_PRINCIPAL", sum(alloc, "PRINCIPAL")),
                Line.dr("CHARGE_RECEIVABLE", sum(alloc, "CHARGE")),
                Line.dr("EXCESS_PAYABLE", sum(alloc, "EXCESS")),
                Line.dr("BAD_DEBT_RECOVERED", sum(alloc, "RECOVERY"))));
        BigDecimal recognised = jdbc.queryForObject("""
                select coalesce(sum(amount), 0) from acc_gl_entry where txn_ref = ? and dr_cr = 'CR'""", BigDecimal.class,
                "NPAINC-" + r.getReceiptNo());
        if (recognised.signum() > 0) {
            accounting.post("REV-NPAINC-" + r.getReceiptNo(), loan.branchId(), businessDate.today(), List.of(
                    Line.dr("INTEREST_INCOME", recognised), Line.cr("INTEREST_SUSPENSE", recognised)));
        }
        r.reverse();
        jdbc.update("update lms_receipt_reversal set status = 'APPROVED', approved_by = ?, approved_at = now() where receipt_id = ?",
                approver, r.getId());
        audit.record(AUDIT, r.getId(), "REVERSED", Map.of("status", "SUCCESS"), Map.of("status", "REVERSED",
                "receiptNo", r.getReceiptNo(), "amount", r.getAmount()));
    }

    private Receipt receipt(Long loanId, Long receiptId, UserContext user) {
        LoanView loan = loans.find(loanId).orElseThrow(() -> new NotFoundException("LMS-404", "Loan not found"));
        if (!dataScope.canAccessBranch(user, loan.branchId())) {
            throw new NotFoundException("LMS-404", "Loan not found");
        }
        return receipts.findById(receiptId).filter(x -> x.getLoanAccountId().equals(loanId))
                .orElseThrow(() -> new NotFoundException("RCP-404", "Receipt not found"));
    }

    private List<Appropriation.Allocation> allocations(Long receiptId) {
        return jdbc.query("""
                select component, coalesce(installment_no::bigint, charge_id), amount, bucket from lms_receipt_allocation
                where receipt_id = ? order by id""",
                (rs, i) -> new Appropriation.Allocation(rs.getString(1), rs.getObject(2) == null ? null : rs.getLong(2),
                        rs.getBigDecimal(3), rs.getString(4)), receiptId);
    }

    private static BigDecimal sum(List<Appropriation.Allocation> a, String component) {
        return a.stream().filter(x -> component.equals(x.component())).map(Appropriation.Allocation::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
