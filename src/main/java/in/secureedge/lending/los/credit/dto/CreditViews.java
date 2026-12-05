package in.secureedge.lending.los.credit.dto;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Read model of the credit-assessment panel. */
public final class CreditViews {

    private CreditViews() {
    }

    public record Summary(Long applicationId, String applicationStatus, boolean creditStage, ProductTerms product,
            BigDecimal requestedAmount, int tenureMonths, List<ApplicantCredit> applicants, List<Obligation> obligations,
            List<CollateralView> collaterals, JsonNode eligibility, Score score, BigDecimal indicativeRoi,
            boolean assessmentStale, List<String> blockers, Actions actions) {
    }

    public record ProductTerms(String code, boolean secured, BigDecimal cardRate, BigDecimal maxFoir, BigDecimal maxLtv,
            BigDecimal minAmount, BigDecimal maxAmount) {
    }

    public record ApplicantCredit(Long applicantId, String name, String role, boolean incomeConsidered,
            String employmentType, BigDecimal monthlyIncome, ConsentView consent, Bureau bureau) {
    }

    public record ConsentView(String mode, String reference, Instant capturedAt, String capturedByName) {
    }

    public record Bureau(Long id, String bureau, String outcome, Integer score, LocalDate pulledOn, LocalDate validTill,
            boolean reused, String message, JsonNode summary) {
    }

    public record Obligation(Long id, Long applicantId, String lender, String loanType, BigDecimal emi,
            BigDecimal outstanding, String source, boolean considered, String exclusionReason) {
    }

    public record CollateralView(Long id, String type, String description, BigDecimal marketValue,
            LocalDate valuationDate, String valuer) {
    }

    public record Score(String scorecard, int version, BigDecimal total, String grade, String decision,
            BigDecimal roiPremium, JsonNode breakdown, Instant at) {
    }

    public record Actions(boolean canConsent, boolean canPull, boolean canEditObligations, boolean canAddCollateral,
            boolean canAssess, boolean canComplete) {
    }
}
