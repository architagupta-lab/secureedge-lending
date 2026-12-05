package in.secureedge.lending.lms.loanaccount.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import lombok.Getter;
import org.hibernate.annotations.Immutable;

/**
 * One immutable ledger line (lms_ledger_entry, Blueprint 5 / 5.4). Never updated or deleted (no setters,
 * {@code @Immutable}, and the DB grants are append-only in prod). Fix mistakes with a REVERSAL entry.
 * Sign convention: DR increases what the borrower owes on that component, CR reduces it.
 */
@Getter
@Entity
@Immutable
@Table(name = "lms_ledger_entry")
public class LedgerEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "loan_account_id", nullable = false)
    private Long loanAccountId;

    @Column(name = "txn_no", nullable = false)
    private String txnNo;

    /** DISBURSAL, EMI_DUE, RECEIPT, ACCRUAL, CHARGE, WAIVER, REVERSAL, PREPAYMENT, WRITE_OFF */
    @Column(name = "txn_type", nullable = false)
    private String txnType;

    /** PRINCIPAL, INTEREST, CHARGE, EXCESS */
    @Column(nullable = false)
    private String component;

    @Column(name = "dr_cr", nullable = false)
    private String drCr;

    @Column(nullable = false)
    private BigDecimal amount;

    @Column(name = "value_date", nullable = false)
    private LocalDate valueDate;

    @Column(name = "posting_date", nullable = false)
    private LocalDate postingDate;

    @Column(name = "reversal_of")
    private Long reversalOf;

    @Column(name = "ref_no")
    private String refNo;

    @Column(name = "installment_no")
    private Integer installmentNo;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected LedgerEntry() {
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    public LedgerEntry(Long loanAccountId, String txnNo, String txnType, String component, String drCr, BigDecimal amount,
            LocalDate valueDate, LocalDate postingDate, String refNo, Integer installmentNo) {
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("Ledger amount must be positive");
        }
        this.loanAccountId = loanAccountId;
        this.txnNo = txnNo;
        this.txnType = txnType;
        this.component = component;
        this.drCr = drCr;
        this.amount = amount;
        this.valueDate = valueDate;
        this.postingDate = postingDate;
        this.refNo = refNo;
        this.installmentNo = installmentNo;
        this.createdAt = Instant.now();
    }
}
