package in.secureedge.lending.lms.disbursal.service;

import in.secureedge.lending.lms.disbursal.model.Disbursal;
import in.secureedge.lending.lms.disbursal.repository.DisbursalRepository;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi.LoanView;
import in.secureedge.lending.los.kyc.api.KycApi;
import in.secureedge.lending.los.kyc.api.VerifiedBankAccount;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.util.Masking;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.integration.api.CheckResult;
import in.secureedge.lending.platform.integration.api.IdentityVerificationPort;
import in.secureedge.lending.platform.integration.api.OutboxApi;
import in.secureedge.lending.platform.integration.api.VerificationStatus;
import in.secureedge.lending.platform.security.api.DataScopeService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Disbursal request (API). The payout itself is {@link CbsDisbursalHandler} (outbox). */
@Service
@RequiredArgsConstructor
public class DisbursalService {

    static final String EVENT = CbsDisbursalHandler.EVENT;
    private static final String AUDIT = "LMS_DISBURSAL";

    private final DisbursalRepository disbursals;
    private final LoanAccountApi loans;
    private final KycApi kyc;
    private final IdentityVerificationPort verifyEdge;
    private final OutboxApi outbox;
    private final BusinessDateService businessDate;
    private final DataScopeService dataScope;
    private final AuditApi audit;

    /** POST /loan-accounts/{id}/disbursals with Idempotency-Key. Payout happens asynchronously via the outbox. */
    @Transactional
    public Disbursal request(Long loanId, BigDecimal amount, String mode, String idempotencyKey, UserContext user) {
        var existing = disbursals.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return existing.get(); // safe retry of the same request
        }
        businessDate.requireOpen(); // no money postings while EOD holds the day
        LoanView loan = loans.lockForUpdate(loanId);
        if (!dataScope.canAccessBranch(user, loan.branchId())) {
            throw new NotFoundException("LMS-404", "Loan not found");
        }
        if (!Set.of("CREATED", "PARTIALLY_DISBURSED").contains(loan.status())) {
            throw new BusinessException("DSB-101", "Loan is " + loan.status() + " - nothing to disburse");
        }
        List<Disbursal> previous = disbursals.findByLoanAccountIdOrderByIdAsc(loanId);
        if (previous.stream().anyMatch(d -> "INITIATED".equals(d.getStatus()))) {
            throw new BusinessException("DSB-102", "A disbursal is already in progress for this loan");
        }
        BigDecimal undisbursed = loan.sanctionedAmount().subtract(loan.disbursedAmount());
        BigDecimal amt = amount == null ? undisbursed : amount;
        if (amt.signum() <= 0 || amt.compareTo(undisbursed) > 0) {
            throw new BusinessException("DSB-103", "Amount must be between 1 and the undisbursed " + undisbursed.toPlainString());
        }
        boolean first = previous.stream().noneMatch(d -> "SUCCESS".equals(d.getStatus()));
        BigDecimal fee = first ? loan.processingFee() : BigDecimal.ZERO;
        BigDecimal gst = first ? loan.feeGst() : BigDecimal.ZERO;
        if (amt.compareTo(fee.add(gst)) <= 0) {
            throw new BusinessException("DSB-103", "First tranche must exceed the processing fee + GST");
        }

        // Blueprint 5.1.1: beneficiary re-verified via Verify Edge just before payout; only the borrower's own account
        VerifiedBankAccount acc = kyc.verifiedBankAccount(loan.applicationId()).orElseThrow(() ->
                new BusinessException("DSB-104", "No verified bank account for the borrower"));
        CheckResult check = verifyEdge.verifyBankAccount(acc.accountNumber(), acc.ifsc(), acc.accountHolderName(),
                loan.loanNo() + "/DSB");
        if (check.status() != VerificationStatus.VERIFIED || !sameName(check.nameReturned(), acc.accountHolderName())) {
            audit.record(AUDIT, loanId, "BENEFICIARY_REVERIFY_FAILED", null, Map.of("status", check.status().name(),
                    "account", Masking.last4(acc.accountNumber())));
            throw new BusinessException("DSB-105", "Beneficiary re-verification failed (" + check.status()
                    + ") - the account no longer matches the borrower");
        }
        Disbursal d = disbursals.save(Disbursal.builder().loanAccountId(loanId).trancheNo(previous.size() + 1).amount(amt)
                .deductedFee(fee).deductedGst(gst).mode(mode).beneficiaryAccount(acc.accountNumber()).ifsc(acc.ifsc())
                .idempotencyKey(idempotencyKey).requestedBy(user.userId()).build());
        outbox.enqueue(EVENT, "LMS_DISBURSAL", d.getId(), "{\"disbursalId\":" + d.getId() + "}");
        audit.record(AUDIT, d.getId(), "REQUESTED", null, Map.of("loanNo", loan.loanNo(), "amount", amt,
                "net", d.netAmount(), "mode", mode, "account", Masking.last4(acc.accountNumber())));
        return d;
    }

    @Transactional(readOnly = true)
    public List<Disbursal> list(Long loanId) {
        return disbursals.findByLoanAccountIdOrderByIdAsc(loanId);
    }

    /** Loose equality for the name the bank returns vs the verified holder name (case / spaces / dots). */
    private static boolean sameName(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return a.replaceAll("[^A-Za-z]", "").equalsIgnoreCase(b.replaceAll("[^A-Za-z]", ""));
    }
}
