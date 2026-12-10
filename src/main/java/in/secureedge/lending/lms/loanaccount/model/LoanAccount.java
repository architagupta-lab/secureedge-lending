package in.secureedge.lending.lms.loanaccount.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.Builder;
import lombok.Getter;

/**
 * Loan account (lms_loan_account). Status per Blueprint 5.2. Money balances are NOT stored here - they
 * are derived from lms_ledger_entry; only the cumulative disbursed amount and the DPD snapshot are kept.
 */
@Getter
@Entity
@Table(name = "lms_loan_account")
public class LoanAccount extends AuditableEntity {

    public enum Status { CREATED, PARTIALLY_DISBURSED, ACTIVE, OVERDUE, NPA, RESTRUCTURED, FORECLOSURE_REQUESTED,
        CLOSED, WRITTEN_OFF, CANCELLED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "loan_no", nullable = false, unique = true)
    private String loanNo;

    @Column(name = "application_id", nullable = false, unique = true)
    private Long applicationId;

    @Column(name = "sanction_id", nullable = false)
    private Long sanctionId;

    @Column(name = "customer_id", nullable = false)
    private Long customerId;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "product_code", nullable = false)
    private String productCode;

    @Column(name = "branch_id", nullable = false)
    private Long branchId;

    @Column(name = "sanctioned_amount", nullable = false)
    private BigDecimal sanctionedAmount;

    @Column(name = "disbursed_amount", nullable = false)
    private BigDecimal disbursedAmount;

    @Column(nullable = false)
    private BigDecimal roi;

    @Column(name = "tenure_months", nullable = false)
    private int tenureMonths;

    @Column(name = "emi_amount", nullable = false)
    private BigDecimal emiAmount;

    @Column(name = "processing_fee", nullable = false)
    private BigDecimal processingFee;

    @Column(name = "fee_gst", nullable = false)
    private BigDecimal feeGst;

    @Column(name = "emi_day", nullable = false)
    private int emiDay;

    @Column(name = "first_emi_date")
    private LocalDate firstEmiDate;

    @Column(name = "maturity_date")
    private LocalDate maturityDate;

    @Column(name = "schedule_version", nullable = false)
    private int scheduleVersion;

    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(name = "asset_class", nullable = false)
    private String assetClass;

    @Column(nullable = false)
    private int dpd;

    @Column(name = "npa_date")
    private LocalDate npaDate;

    @Column(name = "cbs_account_no")
    private String cbsAccountNo;

    /** FIXED / FLOATING, copied from the product version at handoff (a later product change does not alter the loan). */
    @Column(name = "interest_type", nullable = false)
    private String interestType = "FIXED";

    /** External benchmark of a floating loan (e.g. REPO). */
    @Column(name = "benchmark")
    private String benchmark;

    /** Loan spread over the benchmark; fixed on the first reset from the benchmark in force at disbursal. */
    @Column(name = "spread")
    private BigDecimal spread;

    @Column(name = "roi_reset_on")
    private LocalDate roiResetOn;

    @Column(name = "mandate_type")
    private String mandateType;

    private String umrn;

    @Column(name = "restructured_on")
    private LocalDate restructuredOn;

    @Column(name = "monitoring_until")
    private LocalDate monitoringUntil;

    @Column(name = "written_off_on")
    private LocalDate writtenOffOn;

    @Column(name = "written_off_amount")
    private BigDecimal writtenOffAmount;

    protected LoanAccount() {
    }

    @Builder
    @SuppressWarnings("checkstyle:ParameterNumber")
    LoanAccount(String loanNo, Long applicationId, Long sanctionId, Long customerId, Long productId, String productCode,
            Long branchId, BigDecimal sanctionedAmount, BigDecimal roi, int tenureMonths, BigDecimal emiAmount,
            BigDecimal processingFee, BigDecimal feeGst, int emiDay, String mandateType, String umrn) {
        this.loanNo = loanNo;
        this.applicationId = applicationId;
        this.sanctionId = sanctionId;
        this.customerId = customerId;
        this.productId = productId;
        this.productCode = productCode;
        this.branchId = branchId;
        this.sanctionedAmount = sanctionedAmount;
        this.disbursedAmount = BigDecimal.ZERO;
        this.roi = roi;
        this.tenureMonths = tenureMonths;
        this.emiAmount = emiAmount;
        this.processingFee = processingFee;
        this.feeGst = feeGst;
        this.emiDay = emiDay;
        this.mandateType = mandateType;
        this.umrn = umrn;
        this.status = Status.CREATED;
        this.assetClass = "STANDARD";
    }

    public BigDecimal undisbursed() {
        return sanctionedAmount.subtract(disbursedAmount);
    }

    /** @return true when the loan is now fully disbursed */
    public boolean addDisbursal(BigDecimal amount) {
        disbursedAmount = disbursedAmount.add(amount);
        boolean full = disbursedAmount.compareTo(sanctionedAmount) == 0;
        status = full ? Status.ACTIVE : Status.PARTIALLY_DISBURSED;
        return full;
    }

    public void scheduleGenerated(int version, LocalDate first, LocalDate maturity) {
        this.scheduleVersion = version;
        this.firstEmiDate = first;
        this.maturityDate = maturity;
    }

    public void floatingTerms(String type, String benchmarkCode) {
        this.interestType = type == null ? "FIXED" : type;
        this.benchmark = benchmarkCode;
    }

    public void fixSpread(BigDecimal loanSpread) {
        this.spread = loanSpread;
    }

    public void linkCbs(String account) {
        this.cbsAccountNo = account;
    }

    /** IRACP result. @return true when the loan has just become NPA */
    public boolean classify(String newClass, LocalDate newNpaDate) {
        boolean npaNow = in.secureedge.lending.platform.common.finance.AssetClassifier.isNpaClass(newClass);
        boolean wasNpa = in.secureedge.lending.platform.common.finance.AssetClassifier.isNpaClass(assetClass);
        this.assetClass = newClass;
        this.npaDate = newNpaDate;
        if (npaNow && (status == Status.ACTIVE || status == Status.OVERDUE)) {
            status = Status.NPA;
        } else if (!npaNow && status == Status.NPA) {
            status = dpd > 0 ? Status.OVERDUE : Status.ACTIVE;
        }
        return npaNow && !wasNpa;
    }

    public void rescheduled(BigDecimal newEmi, int newTenure, int version, LocalDate maturity) {
        this.emiAmount = newEmi;
        this.tenureMonths = newTenure;
        this.scheduleVersion = version;
        this.maturityDate = maturity;
    }

    /** Due-date change: new EMI day and schedule version (EMI and tenure unchanged). */
    public void dueDayChanged(int newEmiDay, int version, LocalDate maturity) {
        this.emiDay = newEmiDay;
        this.scheduleVersion = version;
        this.maturityDate = maturity;
    }

    /** Floating-rate reset: new ROI from today; the schedule is regenerated by the caller. */
    public void roiReset(BigDecimal newRoi, LocalDate on) {
        this.roi = newRoi;
        this.roiResetOn = on;
    }

    public void restructured(BigDecimal newRoi, BigDecimal newEmi, int newTenure, int version, LocalDate maturity,
            LocalDate on, LocalDate monitoringEnd) {
        this.roi = newRoi;
        rescheduled(newEmi, newTenure, version, maturity);
        this.restructuredOn = on;
        this.monitoringUntil = monitoringEnd;
        this.status = Status.RESTRUCTURED;
        this.dpd = 0;
    }

    public void writtenOff(BigDecimal amount, LocalDate on) {
        this.status = Status.WRITTEN_OFF;
        this.writtenOffOn = on;
        this.writtenOffAmount = amount;
    }

    public void close() {
        this.status = Status.CLOSED;
        this.dpd = 0;
    }

    public boolean isNpa() {
        return in.secureedge.lending.platform.common.finance.AssetClassifier.isNpaClass(assetClass);
    }

    /** DPD snapshot from EOD; ACTIVE <-> OVERDUE follow DPD (NPA handled by asset classification). */
    public void updateDpd(int newDpd) {
        this.dpd = newDpd;
        if (status == Status.ACTIVE && newDpd > 0) {
            status = Status.OVERDUE;
        } else if (status == Status.OVERDUE && newDpd == 0) {
            status = Status.ACTIVE;
        }
    }
}
