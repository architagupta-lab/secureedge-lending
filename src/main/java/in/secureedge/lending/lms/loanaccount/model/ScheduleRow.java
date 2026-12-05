package in.secureedge.lending.lms.loanaccount.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.Getter;

/** Repayment schedule line (lms_repayment_schedule). New version on prepayment / ROI reset / restructure. */
@Getter
@Entity
@Table(name = "lms_repayment_schedule")
public class ScheduleRow {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "loan_account_id", nullable = false)
    private Long loanAccountId;

    @Column(name = "schedule_version", nullable = false)
    private int scheduleVersion;

    @Column(name = "installment_no", nullable = false)
    private int installmentNo;

    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;

    @Column(name = "opening_principal", nullable = false)
    private BigDecimal openingPrincipal;

    @Column(nullable = false)
    private BigDecimal principal;

    @Column(nullable = false)
    private BigDecimal interest;

    @Column(nullable = false)
    private BigDecimal emi;

    @Column(name = "closing_principal", nullable = false)
    private BigDecimal closingPrincipal;

    protected ScheduleRow() {
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    public ScheduleRow(Long loanAccountId, int version, int no, LocalDate dueDate, BigDecimal opening, BigDecimal principal,
            BigDecimal interest, BigDecimal emi, BigDecimal closing) {
        this.loanAccountId = loanAccountId;
        this.scheduleVersion = version;
        this.installmentNo = no;
        this.dueDate = dueDate;
        this.openingPrincipal = opening;
        this.principal = principal;
        this.interest = interest;
        this.emi = emi;
        this.closingPrincipal = closing;
    }
}
