package in.secureedge.lending.lms.charges.model;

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

/** A levied charge (lms_charge). total = amount + gst; paid tracked here, money movements in the ledger. */
@Getter
@Entity
@Table(name = "lms_charge")
public class Charge {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "loan_account_id", nullable = false)
    private Long loanAccountId;

    @Column(name = "charge_code", nullable = false)
    private String chargeCode;

    @Column(name = "dedup_key", nullable = false, unique = true)
    private String dedupKey;

    @Column(nullable = false)
    private BigDecimal amount;

    @Column(nullable = false)
    private BigDecimal gst;

    @Column(nullable = false)
    private BigDecimal paid;

    @Column(name = "levied_on", nullable = false)
    private LocalDate leviedOn;

    /** DUE, PAID, WAIVED */
    @Column(nullable = false)
    private String status;

    @Version
    private long version;

    protected Charge() {
    }

    public Charge(Long loanAccountId, String chargeCode, String dedupKey, BigDecimal amount, BigDecimal gst,
            LocalDate leviedOn) {
        this.loanAccountId = loanAccountId;
        this.chargeCode = chargeCode;
        this.dedupKey = dedupKey;
        this.amount = amount;
        this.gst = gst;
        this.paid = BigDecimal.ZERO;
        this.leviedOn = leviedOn;
        this.status = "DUE";
    }

    public BigDecimal outstanding() {
        return amount.add(gst).subtract(paid);
    }

    public void pay(BigDecimal a) {
        if (a.compareTo(outstanding()) > 0) {
            throw new IllegalStateException("Over-allocation on charge " + id);
        }
        paid = paid.add(a);
        status = outstanding().signum() == 0 ? "PAID" : "DUE";
    }

    public void waive() {
        status = "WAIVED";
    }

    public void unpay(BigDecimal a) {
        if (a.compareTo(paid) > 0) {
            throw new IllegalStateException("Reversal exceeds paid on charge " + id);
        }
        paid = paid.subtract(a);
        status = "DUE";
    }
}
