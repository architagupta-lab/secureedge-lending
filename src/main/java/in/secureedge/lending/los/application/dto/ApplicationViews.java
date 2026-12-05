package in.secureedge.lending.los.application.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Read models returned by ApplicationQueryService (mapped to JSON by the web layer as-is). */
public final class ApplicationViews {

    private ApplicationViews() {
    }

    public record ListItem(Long id, String applicationNo, String applicantName, String productCode, Long branchId,
            String channel, BigDecimal requestedAmount, int tenureMonths, String status, LocalDate applicationDate,
            Instant stageEnteredAt) {
    }

    public record Detail(Long id, String applicationNo, String channel, String status, LocalDate applicationDate,
            Instant submittedAt, Instant stageEnteredAt, Product product, Branch branch, Loan loan,
            List<ApplicantView> applicants, List<HistoryView> history, Actions actions, String cancelReasonCode,
            String rejectionReasonCode, long version) {
    }

    public record Product(Long id, String code, String name, BigDecimal minAmount, BigDecimal maxAmount,
            int minTenureMonths, int maxTenureMonths, BigDecimal cardRate) {
    }

    public record Branch(Long id, String code, String name) {
    }

    /** {@code indicativeEmi} uses the product card rate; final ROI is set at sanction. */
    public record Loan(BigDecimal requestedAmount, int tenureMonths, String purpose, BigDecimal indicativeEmi) {
    }

    public record ApplicantView(Long id, String role, String relationship, String name, Long customerId,
            String cifNo, LocalDate dob, String panMasked, String mobileMasked, String emailMasked,
            boolean incomeConsidered, String employmentType, String employer, BigDecimal monthlyIncome) {
    }

    /** {@code userName} is null for system transitions. */
    public record HistoryView(String fromStatus, String toStatus, String action, Long userId, String userName,
            String remarks,
            Long stageDurationSeconds, Instant at) {
    }

    /** What the current user may do next; the UI shows buttons from this, the server re-checks anyway. */
    public record Actions(boolean canEdit, boolean canSubmit, boolean canCancel) {
    }
}
