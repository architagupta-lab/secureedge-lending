package in.secureedge.lending.los.documentation.model;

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
import lombok.Getter;

/** Repayment mandate (los_mandate, Blueprint 8.2). Account number encrypted. */
@Getter
@Entity
@Table(name = "los_mandate")
public class Mandate extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "application_id", nullable = false)
    private Long applicationId;

    @Column(nullable = false)
    private String type;

    private String umrn;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "bank_account", nullable = false)
    private String bankAccount;

    @Column(nullable = false)
    private String ifsc;

    @Column(name = "max_amount", nullable = false)
    private BigDecimal maxAmount;

    @Column(nullable = false)
    private String status;

    private String message;

    @Column(name = "int_log_id")
    private Long intLogId;

    protected Mandate() {
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    public Mandate(Long applicationId, String type, String umrn, String bankAccount, String ifsc, BigDecimal maxAmount,
            String status, String message, Long intLogId) {
        this.applicationId = applicationId;
        this.type = type;
        this.umrn = umrn;
        this.bankAccount = bankAccount;
        this.ifsc = ifsc;
        this.maxAmount = maxAmount;
        this.status = status;
        this.message = message;
        this.intLogId = intLogId;
    }
}
