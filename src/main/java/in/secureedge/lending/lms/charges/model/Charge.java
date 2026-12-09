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

    /** Part of amount + gst forgiven by approved waivers (lms_waiver). */
    @Column(nullable = false)
    private BigDecimal waived;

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
        this.waived = BigDecimal.ZERO;
        this.leviedOn = leviedOn;
        this.status = "DUE";
    }

    public BigDecimal outstanding() {
        return amount.add(gst).subtract(paid).subtract(waived);
    }

    public void pay(BigDecimal a) {
        if (a.compareTo(outstanding()) > 0) {
            throw new IllegalStateException("Over-allocation on charge " + id);
        }
        paid = paid.add(a);
        status = outstanding().signum() == 0 ? "PAID" : "DUE";
    }

    /** Technical write-off: every open charge is marked WAIVED (the ledger balance is written off separately). */
    public void waive() {
        status = "WAIVED";
    }

    /** Approved waiver of {@code a} (part or all of the outstanding). Fully settled by a waiver -> WAIVED. */
    public void waive(BigDecimal a) {
        if (a.signum() <= 0 || a.compareTo(outstanding()) > 0) {
            throw new IllegalStateException("Waiver exceeds outstanding on charge " + id);
        }
        waived = waived.add(a);
        if (outstanding().signum() == 0) {
            status = "WAIVED";
        }
    }

    /** Cancels an unpaid levy: fully waived, dedup key released (suffix) so a fresh levy is possible. */
    public void cancel() {
        if (paid.signum() != 0 || waived.signum() != 0) {
            throw new IllegalStateException("Charge " + id + " is already settled in part; cannot cancel");
        }
        waived = amount.add(gst);
        status = "WAIVED";
        dedupKey = dedupKey + "#X" + id;
    }

    public void unpay(BigDecimal a) {
        if (a.compareTo(paid) > 0) {
            throw new IllegalStateException("Reversal exceeds paid on charge " + id);
        }
        paid = paid.subtract(a);
        status = outstanding().signum() > 0 ? "DUE" : status;
    }
}
