package in.secureedge.lending.lms.loanaccount.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.Getter;

/** A raised instalment demand (lms_installment_due) and how much of it is paid. */
@Getter
@Entity
@Table(name = "lms_installment_due")
public class InstallmentDue {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "loan_account_id", nullable = false)
    private Long loanAccountId;

    @Column(name = "installment_no", nullable = false)
    private int installmentNo;

    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;

    @Column(name = "principal_due", nullable = false)
    private BigDecimal principalDue;

    @Column(name = "interest_due", nullable = false)
    private BigDecimal interestDue;

    @Column(name = "principal_paid", nullable = false)
    private BigDecimal principalPaid;

    @Column(name = "interest_paid", nullable = false)
    private BigDecimal interestPaid;

    @Column(name = "fully_paid_date")
    private LocalDate fullyPaidDate;

    @Version
    private long version;

    protected InstallmentDue() {
    }

    public InstallmentDue(Long loanAccountId, int no, LocalDate dueDate, BigDecimal principalDue, BigDecimal interestDue) {
        this.loanAccountId = loanAccountId;
        this.installmentNo = no;
        this.dueDate = dueDate;
        this.principalDue = principalDue;
        this.interestDue = interestDue;
        this.principalPaid = BigDecimal.ZERO;
        this.interestPaid = BigDecimal.ZERO;
    }

    public BigDecimal interestOutstanding() {
        return interestDue.subtract(interestPaid);
    }

    public BigDecimal principalOutstanding() {
        return principalDue.subtract(principalPaid);
    }

    public BigDecimal outstanding() {
        return interestOutstanding().add(principalOutstanding());
    }

    @Column(name = "settled_by_restructure", nullable = false)
    private boolean settledByRestructure;

    /** Raised dues folded into restructured terms: no longer demanded (principal stays outstanding in the ledger). */
    public void foldIntoRestructure(LocalDate date) {
        this.interestPaid = interestDue;
        this.principalPaid = principalDue;
        this.fullyPaidDate = date;
        this.settledByRestructure = true;
    }

    /** Undo of a payment (receipt reversal / NACH return). */
    public void unpay(String component, BigDecimal amount) {
        if ("INTEREST".equals(component)) {
            if (amount.compareTo(interestPaid) > 0) {
                throw new IllegalStateException("Reversal exceeds interest paid on instalment " + installmentNo);
            }
            interestPaid = interestPaid.subtract(amount);
        } else {
            if (amount.compareTo(principalPaid) > 0) {
                throw new IllegalStateException("Reversal exceeds principal paid on instalment " + installmentNo);
            }
            principalPaid = principalPaid.subtract(amount);
        }
        fullyPaidDate = null;
    }

    public void pay(String component, BigDecimal amount, LocalDate valueDate) {
        if ("INTEREST".equals(component)) {
            if (amount.compareTo(interestOutstanding()) > 0) {
                throw new IllegalStateException("Over-allocation of interest on instalment " + installmentNo);
            }
            interestPaid = interestPaid.add(amount);
        } else {
            if (amount.compareTo(principalOutstanding()) > 0) {
                throw new IllegalStateException("Over-allocation of principal on instalment " + installmentNo);
            }
            principalPaid = principalPaid.add(amount);
        }
        if (outstanding().signum() == 0) {
            fullyPaidDate = valueDate;
        }
    }
}
