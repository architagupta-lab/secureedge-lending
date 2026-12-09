package in.secureedge.lending.lms.loanaccount.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/** Loan account operations used by disbursal and repayment. All money movements go through the ledger. */
public interface LoanAccountApi {

    Optional<LoanView> find(Long loanId);

    /** Locks the loan row (SELECT ... FOR UPDATE) - Blueprint 7.4 rule 7 for parallel receipts. */
    LoanView lockForUpdate(Long loanId);

    void setCbsAccount(Long loanId, String cbsAccountNo);

    /**
     * Books a successful disbursal: DISBURSAL ledger entry, upfront fee deducted (CHARGE + RECEIPT), GL journal,
     * and - when fully disbursed - schedule v1 and status ACTIVE. @return true when the loan became ACTIVE now.
     */
    boolean bookDisbursal(Long loanId, BigDecimal amount, BigDecimal fee, BigDecimal feeGst, LocalDate valueDate, String ref);

    Balances balances(Long loanId);

    /** Loans being serviced (ACTIVE, OVERDUE, NPA, RESTRUCTURED) - for EOD jobs in other modules. */
    List<Long> servicedLoanIds();

    /** Raised, not fully paid instalments (oldest first). */
    List<OpenDue> openDues(Long loanId);

    /** Books receipt allocations: RECEIPT ledger entries + instalment paid amounts. */
    void bookAllocations(Long loanId, String receiptRef, LocalDate valueDate, List<Booking> bookings);

    /** Levies a charge: ledger CHARGE DR + GL (Dr charge receivable / Cr charge income [+ GST payable]). */
    void bookCharge(Long loanId, String chargeRef, String chargeCode, java.math.BigDecimal amount,
            java.math.BigDecimal gst, LocalDate valueDate);

    /**
     * Books an approved charge waiver: ledger WAIVER CHARGE CR + GL reversing the levy
     * (Dr charge income, Dr GST payable / Cr charge receivable).
     */
    void bookWaiver(Long loanId, String waiverRef, String chargeCode, BigDecimal base, BigDecimal gst, LocalDate valueDate);

    /** Reverses a receipt's bookings: REVERSAL ledger entries (DR) and instalment paid amounts restored. */
    void reverseAllocations(Long loanId, String receiptRef, LocalDate valueDate, List<Booking> bookings);

    /** Borrower ids with serviced loans (borrower-level classification items). */
    List<Long> servicedCustomerIds();

    /** All serviced loans of a borrower. */
    List<LoanView> servicedLoansOfCustomer(Long customerId);

    /**
     * Applies an IRACP result: asset class, NPA date, status (NPA / back to ACTIVE or OVERDUE), history row,
     * and on becoming NPA the reversal of unrealised interest from income to interest suspense.
     */
    void applyClassification(Long loanId, String assetClass, LocalDate npaDate, LocalDate businessDate);

    /**
     * What the communication journeys need (Blueprint 16.4): next instalment after {@code asOf}, DPD, overdue amount,
     * auto-debit. Risk signals (bounces, broken promises) are added by collections.
     */
    in.secureedge.lending.platform.communication.api.CommunicationApi.LoanFacts communicationFacts(Long loanId, LocalDate asOf);

    /** Dates and positions needed for prepayment / foreclosure. */
    ServicingFacts facts(Long loanId);

    /** Broken-period interest at foreclosure: ledger ACCRUAL interest DR + GL (income, or suspense if NPA). */
    void bookBrokenInterest(Long loanId, String ref, BigDecimal amount, LocalDate valueDate);

    /** Uses excess held to pay interest (not instalment-linked) and principal not yet due (PREPAYMENT). */
    void settleFromExcess(Long loanId, String ref, LocalDate valueDate, BigDecimal interest, BigDecimal principal);

    /** New schedule version from the next unraised instalment; updates EMI, tenure, maturity. */
    void reschedule(Long loanId, BigDecimal newEmi, int remainingInstallments, String reason);

    /**
     * Due-date change: new schedule version from the next unraised instalment, first due on {@code firstDue} with the new
     * EMI day; EMI and instalment count unchanged; {@code firstInstalmentAdjustment} (signed) = interest for the days the
     * first due moves, added to that instalment. @return the new maturity date
     */
    LocalDate changeDueDay(Long loanId, int newEmiDay, LocalDate firstDue, BigDecimal firstInstalmentAdjustment, String reason);

    /** Interest type, benchmark and spread of the loan (floating-rate reset, Blueprint 5.1.6). */
    FloatingTerms floatingTerms(Long loanId);

    /** Fixes the loan's spread over its benchmark (set once, on the first reset). */
    void fixSpread(Long loanId, BigDecimal spread);

    /** ROI reset: new ROI from {@code on}, new schedule version from the next unraised instalment. */
    void resetRoi(Long loanId, BigDecimal newRoi, BigDecimal newEmi, int remainingInstallments, LocalDate on, String reason);

    /** Serviced floating-rate loans on a benchmark - for a bulk reset. */
    List<Long> floatingLoanIds(String benchmark);

    /** Marks the loan CLOSED (only when principal, dues, interest and charges are all zero). */
    void close(Long loanId, LocalDate date);

    /**
     * Restructures: overdue interest capitalised (INTEREST CR / PRINCIPAL DR, txn RESTRUCTURE), raised dues settled into
     * the new terms, optional new ROI, M interest-only instalments then amortising EMIs, status RESTRUCTURED, monitoring
     * period = first amortising due + 12 months. @return the new EMI
     */
    BigDecimal restructure(Long loanId, BigDecimal newRoi, int amortisingInstallments, int interestOnlyMonths, String rounding,
            LocalDate date);

    /** Technical write-off: PRINCIPAL / INTEREST / CHARGE written off in the ledger, status WRITTEN_OFF. */
    WriteOff writeOff(Long loanId, LocalDate date);

    /** Refund of excess held: ledger EXCESS DR (REFUND) + GL. */
    void bookRefund(Long loanId, BigDecimal amount, String ref, LocalDate date);

    record FloatingTerms(String interestType, String benchmark, BigDecimal spread, LocalDate roiResetOn,
            LocalDate disbursalDate) {
    }

    record WriteOff(BigDecimal principal, BigDecimal interest, BigDecimal charges) {
    }

    /**
     * Rewrites the derived history from a past value date (task 35): DPD history rows and accrual rows re-derived from
     * value-dated ledger facts, then the loan's current DPD is refreshed for {@code today}.
     */
    HistoryRebuild rebuildHistory(Long loanId, LocalDate from, LocalDate today);

    /** Earliest value date on which each instalment was fully paid (absent while unpaid). */
    java.util.Map<Integer, LocalDate> clearedOn(Long loanId);

    /** Why a backdated recompute cannot be automatic for this loan (schedule changed since the date), if so. */
    Optional<String> recomputeBlocker(Long loanId, LocalDate from);

    /** @param accrualGlPosted month-end accrual GL already posted on/after the date (a true-up is then needed) */
    record HistoryRebuild(int dpdRowsChanged, int accrualRowsChanged, BigDecimal accrualDelta, BigDecimal accrualGlPosted) {
    }

    record ServicingFacts(LocalDate disbursalDate, LocalDate lastDueDate, int nextInstallmentNo, LocalDate nextDueDate,
            int remainingInstallments, int emiDay) {
    }

    record LoanView(Long id, String loanNo, Long applicationId, Long customerId, Long branchId, String productCode,
            BigDecimal sanctionedAmount, BigDecimal disbursedAmount, BigDecimal roi, int tenureMonths, BigDecimal emi,
            String status, int dpd, String cbsAccountNo, BigDecimal processingFee, BigDecimal feeGst, LocalDate firstEmiDate,
            LocalDate maturityDate, String mandateType, String umrn, String assetClass, LocalDate npaDate,
            LocalDate monitoringUntil) {
    }

    record Balances(BigDecimal principalOutstanding, BigDecimal principalDue, BigDecimal interestDue,
            BigDecimal chargesDue, BigDecimal excess, BigDecimal interestAccruedNotDue, BigDecimal totalOverdue) {
    }

    record OpenDue(int installmentNo, LocalDate dueDate, BigDecimal interestOutstanding, BigDecimal principalOutstanding) {
    }

    /** component INTEREST, PRINCIPAL, CHARGE or EXCESS; installmentNo null for EXCESS / CHARGE. */
    record Booking(String component, Integer installmentNo, BigDecimal amount) {
    }
}
