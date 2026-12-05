package in.secureedge.lending.lms.repayment.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.Getter;

/** Money received (lms_receipt). Never edited; a mistake is a reversal (maker-checker, next increment). */
@Getter
@Entity
@Table(name = "lms_receipt")
public class Receipt extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "receipt_no", nullable = false, unique = true)
    private String receiptNo;

    @Column(name = "loan_account_id", nullable = false)
    private Long loanAccountId;

    @Column(nullable = false)
    private String mode;

    @Column(nullable = false)
    private BigDecimal amount;

    @Column(name = "value_date", nullable = false)
    private LocalDate valueDate;

    @Column(name = "external_ref")
    private String externalRef;

    @Column(name = "idempotency_key", nullable = false, unique = true)
    private String idempotencyKey;

    @Column(nullable = false)
    private String status;

    @Column(name = "collected_by")
    private Long collectedBy;

    public void reverse() {
        this.status = "REVERSED";
    }

    protected Receipt() {
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    public Receipt(String receiptNo, Long loanAccountId, String mode, BigDecimal amount, LocalDate valueDate,
            String externalRef, String idempotencyKey, Long collectedBy) {
        this.receiptNo = receiptNo;
        this.loanAccountId = loanAccountId;
        this.mode = mode;
        this.amount = amount;
        this.valueDate = valueDate;
        this.externalRef = externalRef;
        this.idempotencyKey = idempotencyKey;
        this.collectedBy = collectedBy;
        this.status = "SUCCESS";
    }
}
