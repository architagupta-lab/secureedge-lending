package in.secureedge.lending.lms.disbursal.model;

import in.secureedge.lending.platform.common.util.EncryptedStringConverter;
import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.Builder;
import lombok.Getter;

/** One disbursal tranche (lms_disbursal). Beneficiary account encrypted. */
@Getter
@Entity
@Table(name = "lms_disbursal")
public class Disbursal extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "loan_account_id", nullable = false)
    private Long loanAccountId;

    @Column(name = "tranche_no", nullable = false)
    private int trancheNo;

    @Column(nullable = false)
    private BigDecimal amount;

    @Column(name = "deducted_fee", nullable = false)
    private BigDecimal deductedFee;

    @Column(name = "deducted_gst", nullable = false)
    private BigDecimal deductedGst;

    @Column(nullable = false)
    private String mode;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "beneficiary_account", nullable = false)
    private String beneficiaryAccount;

    @Column(nullable = false)
    private String ifsc;

    /** INITIATED, SUCCESS, FAILED */
    @Column(nullable = false)
    private String status;

    private String utr;

    @Column(name = "value_date")
    private LocalDate valueDate;

    @Column(name = "idempotency_key", nullable = false, unique = true)
    private String idempotencyKey;

    @Column(name = "failure_reason")
    private String failureReason;

    @Column(name = "requested_by")
    private Long requestedBy;

    protected Disbursal() {
    }

    @Builder
    @SuppressWarnings("checkstyle:ParameterNumber")
    Disbursal(Long loanAccountId, int trancheNo, BigDecimal amount, BigDecimal deductedFee, BigDecimal deductedGst,
            String mode, String beneficiaryAccount, String ifsc, String idempotencyKey, Long requestedBy) {
        this.loanAccountId = loanAccountId;
        this.trancheNo = trancheNo;
        this.amount = amount;
        this.deductedFee = deductedFee;
        this.deductedGst = deductedGst;
        this.mode = mode;
        this.beneficiaryAccount = beneficiaryAccount;
        this.ifsc = ifsc;
        this.idempotencyKey = idempotencyKey;
        this.requestedBy = requestedBy;
        this.status = "INITIATED";
    }

    public BigDecimal netAmount() {
        return amount.subtract(deductedFee).subtract(deductedGst);
    }

    public void succeeded(String utr, LocalDate valueDate) {
        this.status = "SUCCESS";
        this.utr = utr;
        this.valueDate = valueDate;
    }

    public void failed(String reason) {
        this.status = "FAILED";
        this.failureReason = reason;
    }
}
