package in.secureedge.lending.platform.integration.api;

import java.math.BigDecimal;

/**
 * Core banking (Finacle / BaNCS / Flexcube / in-house - Blueprint 11, decision 15.3b). Side-effect calls
 * go through the outbox. Implementations must be idempotent on {@code reference} (CBS de-duplication).
 */
public interface CbsPort {

    /** Opens (or returns the existing) loan account in CBS for this LMS loan. */
    String ensureLoanAccount(String loanNo, String customerCif, String productCode, BigDecimal amount);

    /**
     * Credits the borrower's account (CBS internal credit or NEFT / RTGS / IMPS). Account number is
     * unmasked - never log the arguments. @return UTR / CBS transaction reference
     */
    /**
     * Posts an aggregated, balanced GL batch for a business date (EOD GlPostingJob). Idempotent on batchRef.
     * @return CBS journal reference
     */
    String postJournal(String batchRef, java.time.LocalDate valueDate, java.util.List<GlLine> lines);

    record GlLine(String glCode, Long branchId, String drCr, BigDecimal amount) {
    }

    String disburse(String cbsLoanAccount, BigDecimal amount, String beneficiaryAccount, String ifsc, String mode,
            String reference);
}
