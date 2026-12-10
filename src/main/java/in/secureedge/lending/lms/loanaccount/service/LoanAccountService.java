package in.secureedge.lending.lms.loanaccount.service;

import in.secureedge.lending.lms.loanaccount.repository.LoanAccountJdbcRepository;
import in.secureedge.lending.lms.loanaccount.config.LmsProperties;

import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.lms.loanaccount.model.InstallmentDue;
import in.secureedge.lending.lms.loanaccount.repository.InstallmentDueRepository;
import in.secureedge.lending.lms.loanaccount.model.LedgerEntry;
import in.secureedge.lending.lms.loanaccount.repository.LedgerEntryRepository;
import in.secureedge.lending.lms.loanaccount.model.LoanAccount;
import in.secureedge.lending.lms.loanaccount.repository.LoanAccountRepository;
import in.secureedge.lending.lms.loanaccount.model.ScheduleRow;
import in.secureedge.lending.lms.loanaccount.repository.ScheduleRowRepository;
import in.secureedge.lending.los.predisbursal.api.event.ApplicationReadyForDisbursalEvent;
import in.secureedge.lending.platform.accounting.api.AccountingApi;
import in.secureedge.lending.platform.accounting.api.AccountingApi.Line;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.finance.DatedScheduleCalculator;
import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.common.money.Rate;
import in.secureedge.lending.platform.masters.api.MastersApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Loan account, ledger postings and derived balances. */
@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(LmsProperties.class)
public class LoanAccountService implements LoanAccountApi {

    private static final String AUDIT = "LMS_LOAN";

    private final LoanAccountRepository loans;
    private final LedgerEntryRepository ledger;
    private final ScheduleRowRepository schedule;
    private final InstallmentDueRepository dues;
    private final AccountingApi accounting;
    private final MastersApi masters;
    private final BusinessDateService businessDate;
    private final AuditApi audit;
    private final LmsProperties props;
    private final LoanAccountJdbcRepository loanAccountJdbcRepository;
    private final HistoryRebuildService historyRebuild;
    private final in.secureedge.lending.platform.product.api.ProductApi products;

    /** LOS -> LMS handoff (Blueprint 11.2 step 2). Idempotent: one loan per application. */
    @Transactional
    public Long createFromHandoff(ApplicationReadyForDisbursalEvent e) {
        Optional<LoanAccount> existing = loans.findByApplicationId(e.applicationId());
        if (existing.isPresent()) {
            return existing.get().getId();
        }
        String branch = masters.findBranch(e.branchId()).orElseThrow().code();
        long seq = loanAccountJdbcRepository.nextLoanNumber();
        String loanNo = "LN/%s/%d/%06d".formatted(branch, businessDate.today().getYear(), seq);
        LoanAccount l = loans.save(LoanAccount.builder().loanNo(loanNo).applicationId(e.applicationId())
                .sanctionId(e.sanctionId()).customerId(e.customerId()).productId(e.productId()).productCode(e.productCode())
                .branchId(e.branchId()).sanctionedAmount(e.amount()).roi(e.roi()).tenureMonths(e.tenureMonths())
                .emiAmount(e.emi()).processingFee(e.processingFee()).feeGst(e.feeGst()).emiDay(props.emiDay())
                .mandateType(e.mandateType()).umrn(e.umrn()).build());
        products.rateTerms(e.productId()).ifPresent(t -> l.floatingTerms(t.interestType(), t.benchmark()));
        audit.record(AUDIT, l.getId(), "CREATED", null, Map.of("loanNo", loanNo, "applicationId", e.applicationId(),
                "sanctionNo", e.sanctionNo(), "amount", e.amount()));
        return l.getId();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<LoanView> find(Long loanId) {
        return loans.findById(loanId).map(LoanAccountService::view);
    }

    @Override
    @Transactional
    public LoanView lockForUpdate(Long loanId) {
        return view(loans.findByIdForUpdate(loanId).orElseThrow(() -> new NotFoundException("LMS-404", "Loan not found")));
    }

    @Override
    @Transactional
    public void setCbsAccount(Long loanId, String cbsAccountNo) {
        loans.findById(loanId).orElseThrow().linkCbs(cbsAccountNo);
    }

    @Override
    @Transactional
    public boolean bookDisbursal(Long loanId, BigDecimal amount, BigDecimal fee, BigDecimal feeGst, LocalDate valueDate,
            String ref) {
        LoanAccount l = loans.findByIdForUpdate(loanId).orElseThrow();
        LocalDate today = businessDate.today();
        String txn = "DSB-" + ref;
        ledger.save(new LedgerEntry(loanId, txn, "DISBURSAL", "PRINCIPAL", "DR", amount, valueDate, today, ref, null));
        BigDecimal upfront = fee.add(feeGst);
        if (upfront.signum() > 0) {
            // fee + GST deducted from the disbursal: levied and settled in the same transaction
            ledger.save(new LedgerEntry(loanId, txn, "CHARGE", "CHARGE", "DR", upfront, valueDate, today, ref, null));
            ledger.save(new LedgerEntry(loanId, txn, "RECEIPT", "CHARGE", "CR", upfront, valueDate, today,
                    ref + " (deducted at disbursal)", null));
        }
        accounting.post(txn, l.getBranchId(), valueDate, List.of(
                Line.dr("LOAN_PRINCIPAL", amount),
                Line.cr("DISBURSAL_PAYABLE", amount.subtract(upfront)),
                Line.cr("FEE_INCOME", fee),
                Line.cr("GST_PAYABLE", feeGst)));
        boolean full = l.addDisbursal(amount);
        if (full) {
            var s = DatedScheduleCalculator.build(Money.of(l.getDisbursedAmount()), new Rate(l.getRoi()), l.getTenureMonths(),
                    Money.of(l.getEmiAmount()), valueDate, l.getEmiDay());
            int version = l.getScheduleVersion() + 1;
            for (var r : s.rows()) {
                schedule.save(new ScheduleRow(loanId, version, r.number(), r.dueDate(), r.opening().amount(),
                        r.principal().amount(), r.interest().amount(), r.emi().amount(), r.closing().amount()));
            }
            l.scheduleGenerated(version, s.firstDueDate(), s.maturityDate());
            audit.record(AUDIT, loanId, "SCHEDULE_V" + version, null, Map.of("firstDue", s.firstDueDate(),
                    "maturity", s.maturityDate(), "bpiDays", s.bpiDays(), "bpi", s.bpi().amount()));
        }
        return full;
    }

    @Override
    @Transactional(readOnly = true)
    public Balances balances(Long loanId) {
        LocalDate today = businessDate.today();
        List<InstallmentDue> raised = dues.findByLoanAccountIdOrderByDueDateAscInstallmentNoAsc(loanId);
        BigDecimal principalDue = raised.stream().map(InstallmentDue::principalOutstanding).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal overdue = raised.stream().filter(d -> d.getDueDate().isBefore(today))
                .map(InstallmentDue::outstanding).reduce(BigDecimal.ZERO, BigDecimal::add);
        LocalDate lastDue = raised.stream().map(InstallmentDue::getDueDate).max(LocalDate::compareTo).orElse(LocalDate.MIN);
        BigDecimal accrued = loanAccountJdbcRepository.sumAccruedInterestSince(loanId, lastDue.equals(LocalDate.MIN) ? LocalDate.of(1900, 1, 1) : lastDue);
        BigDecimal charges = ledger.net(loanId, "CHARGE");
        return new Balances(ledger.net(loanId, "PRINCIPAL"), principalDue, ledger.net(loanId, "INTEREST"), charges,
                ledger.net(loanId, "EXCESS").negate(), accrued, overdue.add(charges));
    }

    @Override
    @Transactional(readOnly = true)
    public List<OpenDue> openDues(Long loanId) {
        return dues.findByLoanAccountIdOrderByDueDateAscInstallmentNoAsc(loanId).stream()
                .filter(d -> d.outstanding().signum() > 0)
                .map(d -> new OpenDue(d.getInstallmentNo(), d.getDueDate(), d.interestOutstanding(), d.principalOutstanding()))
                .toList();
    }

    @Override
    @Transactional
    public void bookAllocations(Long loanId, String receiptRef, LocalDate valueDate, List<Booking> bookings) {
        LocalDate today = businessDate.today();
        for (Booking b : bookings) {
            ledger.save(new LedgerEntry(loanId, "RCP-" + receiptRef, "RECEIPT", b.component(), "CR", b.amount(), valueDate,
                    today, receiptRef, b.installmentNo()));
            if (b.installmentNo() != null && ("INTEREST".equals(b.component()) || "PRINCIPAL".equals(b.component()))) {
                dues.findByLoanAccountIdAndInstallmentNo(loanId, b.installmentNo()).orElseThrow()
                        .pay(b.component(), b.amount(), valueDate);
            }
        }
    }

    @Override
    @Transactional
    public void bookCharge(Long loanId, String chargeRef, String chargeCode, BigDecimal amount, BigDecimal gst,
            LocalDate valueDate) {
        LoanAccount l = loans.findById(loanId).orElseThrow();
        String txn = "CHG-" + chargeRef;
        ledger.save(new LedgerEntry(loanId, txn, "CHARGE", "CHARGE", "DR", amount.add(gst), valueDate,
                businessDate.today(), chargeCode + " " + chargeRef, null));
        accounting.post(txn, l.getBranchId(), valueDate, List.of(Line.dr("CHARGE_RECEIVABLE", amount.add(gst)),
                Line.cr("CHARGE_INCOME", amount), Line.cr("GST_PAYABLE", gst)));
    }

    @Override
    @Transactional
    public void bookWaiver(Long loanId, String waiverRef, String chargeCode, BigDecimal base, BigDecimal gst,
            LocalDate valueDate) {
        LoanAccount l = loans.findByIdForUpdate(loanId).orElseThrow();
        BigDecimal total = base.add(gst);
        if (total.compareTo(ledger.net(loanId, "CHARGE")) > 0) {
            throw new IllegalStateException("Waiver exceeds the charges outstanding on loan " + l.getLoanNo());
        }
        String txn = "WVR-" + waiverRef;
        ledger.save(new LedgerEntry(loanId, txn, "WAIVER", "CHARGE", "CR", total, valueDate, businessDate.today(),
                chargeCode + " waiver " + waiverRef, null));
        accounting.post(txn, l.getBranchId(), valueDate, List.of(Line.dr("CHARGE_INCOME", base), Line.dr("GST_PAYABLE", gst),
                Line.cr("CHARGE_RECEIVABLE", total)));
        audit.record(AUDIT, loanId, "CHARGE_WAIVED", null, Map.of("waiver", waiverRef, "code", chargeCode, "amount", total));
    }

    @Override
    @Transactional
    public void reverseAllocations(Long loanId, String receiptRef, LocalDate valueDate, List<Booking> bookings) {
        LocalDate today = businessDate.today();
        for (Booking b : bookings) {
            ledger.save(new LedgerEntry(loanId, "REV-" + receiptRef, "REVERSAL", b.component(), "DR", b.amount(), valueDate,
                    today, "Reversal of " + receiptRef, b.installmentNo()));
            if (b.installmentNo() != null && ("INTEREST".equals(b.component()) || "PRINCIPAL".equals(b.component()))) {
                dues.findByLoanAccountIdAndInstallmentNo(loanId, b.installmentNo()).orElseThrow()
                        .unpay(b.component(), b.amount());
            }
        }
    }

    // ------------------------------------------------------------------ EOD work (called by the jobs)

    /** Raises demands for instalments due on or before the business date (idempotent). @return raised count */
    @Transactional
    public int raiseDues(Long loanId, LocalDate date) {
        LoanAccount l = loans.findByIdForUpdate(loanId).orElseThrow();
        int n = 0;
        for (ScheduleRow r : schedule.findByLoanAccountIdAndScheduleVersionAndDueDateLessThanEqualOrderByInstallmentNo(
                loanId, l.getScheduleVersion(), date)) {
            if (dues.existsByLoanAccountIdAndInstallmentNo(loanId, r.getInstallmentNo())) {
                continue;
            }
            dues.save(new InstallmentDue(loanId, r.getInstallmentNo(), r.getDueDate(), r.getPrincipal(), r.getInterest()));
            String txn = "DUE-" + l.getLoanNo() + "-" + r.getInstallmentNo();
            ledger.save(new LedgerEntry(loanId, txn, "EMI_DUE", "INTEREST", "DR", r.getInterest(), r.getDueDate(), date,
                    "EMI " + r.getInstallmentNo(), r.getInstallmentNo()));
            // NPA: interest is not recognised as income until collected (Blueprint 10.3) -> interest suspense
            accounting.post(txn, l.getBranchId(), r.getDueDate(), List.of(Line.dr("INTEREST_RECEIVABLE", r.getInterest()),
                    Line.cr(l.isNpa() ? "INTEREST_SUSPENSE" : "INTEREST_INCOME", r.getInterest())));
            n++;
        }
        return n;
    }

    /** Daily accrual: principal outstanding x ROI / 365 (Blueprint 10.3). Idempotent per loan + date. */
    @Transactional
    public void accrue(Long loanId, LocalDate date) {
        LoanAccount l = loans.findById(loanId).orElseThrow();
        BigDecimal principal = ledger.net(loanId, "PRINCIPAL");
        if (principal.signum() <= 0) {
            return;
        }
        BigDecimal amount = principal.multiply(l.getRoi()).divide(BigDecimal.valueOf(36500), 2, java.math.RoundingMode.HALF_UP);
        LocalDate lastDue = dues.findByLoanAccountIdOrderByDueDateAscInstallmentNoAsc(loanId).stream()
                .map(InstallmentDue::getDueDate).filter(d -> !d.isAfter(date)).max(LocalDate::compareTo)
                .orElse(LocalDate.of(1900, 1, 1));
        loanAccountJdbcRepository.upsertInterestAccrual(loanId, date, principal, l.getRoi(), amount, amount, loanId, lastDue, date);
    }

    @Override
    @Transactional
    public HistoryRebuild rebuildHistory(Long loanId, LocalDate from, LocalDate today) {
        HistoryRebuild r = historyRebuild.rebuild(loanId, from, today);
        updateDpd(loanId, today); // current DPD (and today's history row) from the corrected instalment state
        return r;
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.Map<Integer, LocalDate> clearedOn(Long loanId) {
        return historyRebuild.clearedOn(loanId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> recomputeBlocker(Long loanId, LocalDate from) {
        return historyRebuild.blocker(loanId, from);
    }

    /** DPD = business date - due date of the oldest unpaid instalment above tolerance (Blueprint 10.4). */
    @Transactional
    public void updateDpd(Long loanId, LocalDate date) {
        LoanAccount l = loans.findByIdForUpdate(loanId).orElseThrow();
        List<InstallmentDue> unpaid = new ArrayList<>(dues.findByLoanAccountIdOrderByDueDateAscInstallmentNoAsc(loanId)
                .stream().filter(d -> !d.getDueDate().isAfter(date) && d.outstanding().signum() > 0).toList());
        BigDecimal overdue = unpaid.stream().map(InstallmentDue::outstanding).reduce(BigDecimal.ZERO, BigDecimal::add);
        int dpd = 0;
        if (overdue.compareTo(props.dpdTolerance()) > 0) {
            dpd = (int) java.time.temporal.ChronoUnit.DAYS.between(unpaid.get(0).getDueDate(), date);
        }
        l.updateDpd(dpd);
        final int dpdF = dpd;
        String bucket = loanAccountJdbcRepository.findDpdBucketFor(dpdF);
        loanAccountJdbcRepository.upsertDpdHistory(loanId, date, dpd, bucket, overdue);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> servicedLoanIds() {
        return loans.idsByStatus(java.util.EnumSet.of(LoanAccount.Status.ACTIVE, LoanAccount.Status.OVERDUE,
                LoanAccount.Status.NPA, LoanAccount.Status.RESTRUCTURED));
    }

    @Override
    @Transactional(readOnly = true)
    public in.secureedge.lending.platform.communication.api.CommunicationApi.LoanFacts communicationFacts(Long loanId,
            LocalDate asOf) {
        LoanAccount e = loans.findById(loanId).orElseThrow();
        LoanView l = view(e);
        int version = e.getScheduleVersion();
        var next = loanAccountJdbcRepository.findNextInstallment(loanId, version, asOf);
        BigDecimal overdue = l.dpd() > 0 || "WRITTEN_OFF".equals(l.status()) ? balances(loanId).totalOverdue() : BigDecimal.ZERO;
        return new in.secureedge.lending.platform.communication.api.CommunicationApi.LoanFacts(l.id(), l.loanNo(), l.customerId(),
                l.branchId(), l.productCode(), l.emi(), l.firstEmiDate(), l.maturityDate(), l.umrn() != null, l.dpd(), overdue,
                next == null ? null : (Integer) next[0], next == null ? null : (LocalDate) next[1],
                next == null ? null : (BigDecimal) next[2], version, 0, 0, List.of(), Map.of());
    }

    @Override
    @Transactional(readOnly = true)
    public ServicingFacts facts(Long loanId) {
        LoanAccount l = loans.findById(loanId).orElseThrow();
        LocalDate disbursed = loanAccountJdbcRepository.getFirstDisbursalDate(loanId);
        List<InstallmentDue> raised = dues.findByLoanAccountIdOrderByDueDateAscInstallmentNoAsc(loanId);
        LocalDate lastDue = raised.stream().map(InstallmentDue::getDueDate).max(LocalDate::compareTo).orElse(null);
        int next = raised.stream().mapToInt(InstallmentDue::getInstallmentNo).max().orElse(0) + 1;
        List<ScheduleRow> rest = schedule.findByLoanAccountIdAndScheduleVersionOrderByInstallmentNo(loanId, l.getScheduleVersion())
                .stream().filter(r -> r.getInstallmentNo() >= next).toList();
        return new ServicingFacts(disbursed, lastDue, next, rest.isEmpty() ? null : rest.get(0).getDueDate(), rest.size(),
                l.getEmiDay());
    }

    @Override
    @Transactional
    public void bookBrokenInterest(Long loanId, String ref, BigDecimal amount, LocalDate valueDate) {
        if (amount.signum() <= 0) {
            return;
        }
        LoanAccount l = loans.findById(loanId).orElseThrow();
        ledger.save(new LedgerEntry(loanId, "BPI-" + ref, "ACCRUAL", "INTEREST", "DR", amount, valueDate, businessDate.today(),
                "Broken-period interest " + ref, null));
        accounting.post("BPI-" + ref, l.getBranchId(), valueDate, List.of(Line.dr("INTEREST_RECEIVABLE", amount),
                Line.cr(l.isNpa() ? "INTEREST_SUSPENSE" : "INTEREST_INCOME", amount)));
    }

    @Override
    @Transactional
    public void settleFromExcess(Long loanId, String ref, LocalDate valueDate, BigDecimal interest, BigDecimal principal) {
        LoanAccount l = loans.findById(loanId).orElseThrow();
        BigDecimal total = interest.add(principal);
        if (total.compareTo(ledger.net(loanId, "EXCESS").negate()) > 0) {
            throw new IllegalStateException("Excess held is less than the amount to settle");
        }
        LocalDate today = businessDate.today();
        String txn = "SET-" + ref;
        ledger.save(new LedgerEntry(loanId, txn, "PREPAYMENT", "EXCESS", "DR", total, valueDate, today, ref, null));
        if (interest.signum() > 0) {
            ledger.save(new LedgerEntry(loanId, txn, "RECEIPT", "INTEREST", "CR", interest, valueDate, today, ref, null));
        }
        if (principal.signum() > 0) {
            ledger.save(new LedgerEntry(loanId, txn, "PREPAYMENT", "PRINCIPAL", "CR", principal, valueDate, today, ref, null));
        }
        accounting.post(txn, l.getBranchId(), valueDate, List.of(Line.dr("EXCESS_PAYABLE", total),
                Line.cr("INTEREST_RECEIVABLE", interest), Line.cr("LOAN_PRINCIPAL", principal)));
    }

    @Override
    @Transactional
    public void reschedule(Long loanId, BigDecimal newEmi, int remaining, String reason) {
        LoanAccount l = loans.findByIdForUpdate(loanId).orElseThrow();
        ServicingFacts f = facts(loanId);
        BigDecimal principal = ledger.net(loanId, "PRINCIPAL");
        BigDecimal principalDue = dues.findByLoanAccountIdOrderByDueDateAscInstallmentNoAsc(loanId).stream()
                .map(InstallmentDue::principalOutstanding).reduce(BigDecimal.ZERO, BigDecimal::add);
        var s = DatedScheduleCalculator.continuing(Money.of(principal.subtract(principalDue)), new Rate(l.getRoi()), remaining,
                Money.of(newEmi), f.nextDueDate(), l.getEmiDay(), f.nextInstallmentNo());
        int version = l.getScheduleVersion() + 1;
        for (var r : s.rows()) {
            schedule.save(new ScheduleRow(loanId, version, r.number(), r.dueDate(), r.opening().amount(), r.principal().amount(),
                    r.interest().amount(), r.emi().amount(), r.closing().amount()));
        }
        l.rescheduled(newEmi, f.nextInstallmentNo() - 1 + remaining, version, s.maturityDate());
        audit.record(AUDIT, loanId, "SCHEDULE_V" + version, null, Map.of("reason", reason, "emi", newEmi,
                "remaining", remaining, "maturity", s.maturityDate()));
    }

    @Override
    @Transactional
    public LocalDate changeDueDay(Long loanId, int newEmiDay, LocalDate firstDue, BigDecimal adjustment, String reason) {
        LoanAccount l = loans.findByIdForUpdate(loanId).orElseThrow();
        ServicingFacts f = facts(loanId);
        BigDecimal principal = ledger.net(loanId, "PRINCIPAL");
        BigDecimal principalDue = dues.findByLoanAccountIdOrderByDueDateAscInstallmentNoAsc(loanId).stream()
                .map(InstallmentDue::principalOutstanding).reduce(BigDecimal.ZERO, BigDecimal::add);
        var s = DatedScheduleCalculator.continuing(Money.of(principal.subtract(principalDue)), new Rate(l.getRoi()),
                f.remainingInstallments(), Money.of(l.getEmiAmount()), firstDue, newEmiDay, f.nextInstallmentNo());
        int version = l.getScheduleVersion() + 1;
        boolean first = true;
        for (var r : s.rows()) {
            BigDecimal adj = first ? adjustment : BigDecimal.ZERO;
            schedule.save(new ScheduleRow(loanId, version, r.number(), r.dueDate(), r.opening().amount(), r.principal().amount(),
                    r.interest().amount().add(adj), r.emi().amount().add(adj), r.closing().amount()));
            first = false;
        }
        int oldDay = l.getEmiDay();
        l.dueDayChanged(newEmiDay, version, s.maturityDate());
        audit.record(AUDIT, loanId, "SCHEDULE_V" + version, Map.of("emiDay", oldDay),
                Map.of("reason", reason, "emiDay", newEmiDay, "firstDue", firstDue, "adjustment", adjustment,
                        "maturity", s.maturityDate()));
        return s.maturityDate();
    }

    @Override
    @Transactional(readOnly = true)
    public FloatingTerms floatingTerms(Long loanId) {
        LoanAccount l = loans.findById(loanId).orElseThrow();
        return new FloatingTerms(l.getInterestType(), l.getBenchmark(), l.getSpread(), l.getRoiResetOn(),
                loanAccountJdbcRepository.getFirstDisbursalDate(loanId));
    }

    @Override
    @Transactional
    public void fixSpread(Long loanId, BigDecimal spread) {
        loans.findByIdForUpdate(loanId).orElseThrow().fixSpread(spread);
    }

    @Override
    @Transactional
    public void resetRoi(Long loanId, BigDecimal newRoi, BigDecimal newEmi, int remaining, LocalDate on, String reason) {
        LoanAccount l = loans.findByIdForUpdate(loanId).orElseThrow();
        BigDecimal oldRoi = l.getRoi();
        l.roiReset(newRoi, on);
        reschedule(loanId, newEmi, remaining, reason);
        audit.record(AUDIT, loanId, "ROI_RESET", Map.of("roi", oldRoi), Map.of("roi", newRoi, "emi", newEmi,
                "remaining", remaining, "on", on));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> floatingLoanIds(String benchmark) {
        return loans.floatingIds(benchmark, SERVICED);
    }

    @Override
    @Transactional
    public void close(Long loanId, LocalDate date) {
        LoanAccount l = loans.findByIdForUpdate(loanId).orElseThrow();
        for (String c : List.of("PRINCIPAL", "INTEREST", "CHARGE")) {
            if (ledger.net(loanId, c).signum() != 0) {
                throw new IllegalStateException("Loan " + l.getLoanNo() + " still owes " + c);
            }
        }
        l.close();
        audit.record(AUDIT, loanId, "CLOSED", null, Map.of("date", date));
    }

    @Override
    @Transactional
    public BigDecimal restructure(Long loanId, BigDecimal newRoi, int amortising, int interestOnly, String rounding,
            LocalDate date) {
        LoanAccount l = loans.findByIdForUpdate(loanId).orElseThrow();
        String txn = "RST-" + l.getLoanNo() + "-" + date;
        BigDecimal overdueInterest = ledger.net(loanId, "INTEREST");
        if (overdueInterest.signum() > 0) {
            ledger.save(new LedgerEntry(loanId, txn, "RESTRUCTURE", "INTEREST", "CR", overdueInterest, date, date,
                    "Overdue interest capitalised", null));
            ledger.save(new LedgerEntry(loanId, txn, "RESTRUCTURE", "PRINCIPAL", "DR", overdueInterest, date, date,
                    "Overdue interest capitalised", null));
            accounting.post(txn, l.getBranchId(), date, List.of(Line.dr("LOAN_PRINCIPAL", overdueInterest),
                    Line.cr("INTEREST_RECEIVABLE", overdueInterest)));
        }
        dues.findByLoanAccountIdOrderByDueDateAscInstallmentNoAsc(loanId).stream().filter(d -> d.outstanding().signum() > 0)
                .forEach(d -> d.foldIntoRestructure(date));
        BigDecimal principal = ledger.net(loanId, "PRINCIPAL");
        Rate rate = new Rate(newRoi);
        ServicingFacts f = facts(loanId);
        LocalDate cycle = date.withDayOfMonth(Math.min(l.getEmiDay(), date.lengthOfMonth()));
        LocalDate firstDue = (cycle.isAfter(date) ? cycle : cycle.plusMonths(1));
        firstDue = firstDue.withDayOfMonth(Math.min(l.getEmiDay(), firstDue.lengthOfMonth()));
        int no = f.nextInstallmentNo();
        int version = l.getScheduleVersion() + 1;
        BigDecimal monthlyInterest = principal.multiply(newRoi).divide(BigDecimal.valueOf(1200), 2, java.math.RoundingMode.HALF_UP);
        for (int i = 0; i < interestOnly; i++) {
            LocalDate d = firstDue.plusMonths(i);
            d = d.withDayOfMonth(Math.min(l.getEmiDay(), d.lengthOfMonth()));
            schedule.save(new ScheduleRow(loanId, version, no++, d, principal, BigDecimal.ZERO, monthlyInterest, monthlyInterest, principal));
        }
        LocalDate amortStart = firstDue.plusMonths(interestOnly);
        amortStart = amortStart.withDayOfMonth(Math.min(l.getEmiDay(), amortStart.lengthOfMonth()));
        BigDecimal emi = in.secureedge.lending.platform.common.finance.EmiCalculator.emi(Money.of(principal), rate, amortising,
                in.secureedge.lending.platform.common.finance.EmiCalculator.EmiRounding.valueOf(rounding)).amount();
        var s2 = DatedScheduleCalculator.continuing(Money.of(principal), rate, amortising, Money.of(emi), amortStart,
                l.getEmiDay(), no);
        for (var r : s2.rows()) {
            schedule.save(new ScheduleRow(loanId, version, r.number(), r.dueDate(), r.opening().amount(), r.principal().amount(),
                    r.interest().amount(), r.emi().amount(), r.closing().amount()));
        }
        l.restructured(newRoi, emi, no - 1 + amortising, version, s2.maturityDate(), date, amortStart.plusMonths(12));
        audit.record(AUDIT, loanId, "RESTRUCTURED", null, Map.of("capitalisedInterest", overdueInterest, "principal", principal,
                "roi", newRoi, "interestOnlyMonths", interestOnly, "emi", emi, "monitoringUntil", amortStart.plusMonths(12)));
        return emi;
    }

    @Override
    @Transactional
    public WriteOff writeOff(Long loanId, LocalDate date) {
        LoanAccount l = loans.findByIdForUpdate(loanId).orElseThrow();
        String txn = "WOF-" + l.getLoanNo();
        BigDecimal p = ledger.net(loanId, "PRINCIPAL");
        BigDecimal i = ledger.net(loanId, "INTEREST");
        BigDecimal c = ledger.net(loanId, "CHARGE");
        for (var e : List.of(Map.entry("PRINCIPAL", p), Map.entry("INTEREST", i), Map.entry("CHARGE", c))) {
            if (e.getValue().signum() > 0) {
                ledger.save(new LedgerEntry(loanId, txn, "WRITE_OFF", e.getKey(), "CR", e.getValue(), date, date, "Technical write-off", null));
            }
        }
        l.writtenOff(p.add(i).add(c), date);
        return new WriteOff(p, i, c);
    }

    @Override
    @Transactional
    public void bookRefund(Long loanId, BigDecimal amount, String ref, LocalDate date) {
        LoanAccount l = loans.findByIdForUpdate(loanId).orElseThrow();
        if (amount.compareTo(ledger.net(loanId, "EXCESS").negate()) > 0) {
            throw new IllegalStateException("Refund exceeds excess held");
        }
        ledger.save(new LedgerEntry(loanId, "RFD-" + ref, "REFUND", "EXCESS", "DR", amount, date, date, "Excess refund " + ref, null));
        accounting.post("RFD-" + ref, l.getBranchId(), date, List.of(Line.dr("EXCESS_PAYABLE", amount), Line.cr("DISBURSAL_PAYABLE", amount)));
    }

    private static final java.util.EnumSet<LoanAccount.Status> SERVICED = java.util.EnumSet.of(LoanAccount.Status.ACTIVE,
            LoanAccount.Status.OVERDUE, LoanAccount.Status.NPA, LoanAccount.Status.RESTRUCTURED);

    @Override
    @Transactional(readOnly = true)
    public List<Long> servicedCustomerIds() {
        return loans.customerIdsByStatus(SERVICED);
    }

    @Override
    @Transactional(readOnly = true)
    public List<LoanView> servicedLoansOfCustomer(Long customerId) {
        return loans.findByCustomerIdAndStatusInOrderById(customerId, SERVICED).stream().map(LoanAccountService::view).toList();
    }

    @Override
    @Transactional
    public void applyClassification(Long loanId, String assetClass, LocalDate npaDate, LocalDate date) {
        LoanAccount l = loans.findByIdForUpdate(loanId).orElseThrow();
        String before = l.getAssetClass();
        boolean newlyNpa = l.classify(assetClass, npaDate);
        if (newlyNpa) {
            // reverse unrealised interest (due, not collected) from income into suspense
            BigDecimal unrealised = ledger.net(loanId, "INTEREST");
            if (unrealised.signum() > 0) {
                accounting.post("NPAREV-" + l.getLoanNo() + "-" + date, l.getBranchId(), date, List.of(
                        Line.dr("INTEREST_INCOME", unrealised), Line.cr("INTEREST_SUSPENSE", unrealised)));
            }
            audit.record(AUDIT, loanId, "NPA", Map.of("assetClass", before), Map.of("assetClass", assetClass,
                    "npaDate", npaDate, "interestReversed", unrealised));
        } else if (!before.equals(assetClass)) {
            audit.record(AUDIT, loanId, "RECLASSIFIED", Map.of("assetClass", before), Map.of("assetClass", assetClass));
        }
        loanAccountJdbcRepository.upsertAssetClassification(loanId, date, assetClass, npaDate, l.getDpd());
    }

    public List<Long> loansIn(java.util.Collection<LoanAccount.Status> statuses) {
        return loans.idsByStatus(statuses);
    }

    static LoanView view(LoanAccount l) {
        return new LoanView(l.getId(), l.getLoanNo(), l.getApplicationId(), l.getCustomerId(), l.getBranchId(),
                l.getProductCode(), l.getSanctionedAmount(), l.getDisbursedAmount(), l.getRoi(), l.getTenureMonths(),
                l.getEmiAmount(), l.getStatus().name(), l.getDpd(), l.getCbsAccountNo(), l.getProcessingFee(), l.getFeeGst(),
                l.getFirstEmiDate(), l.getMaturityDate(), l.getMandateType(), l.getUmrn(), l.getAssetClass(), l.getNpaDate(),
                l.getMonitoringUntil());
    }
}
