package in.secureedge.lending.los.application.api;

import java.math.BigDecimal;

/** Declared income of an applicant, for eligibility. monthlyIncome null when not captured. */
public record ApplicantIncome(Long applicantId, Long customerId, String role, String name, boolean incomeConsidered,
        String employmentType, BigDecimal monthlyIncome) {
}
