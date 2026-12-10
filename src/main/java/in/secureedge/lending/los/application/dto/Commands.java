package in.secureedge.lending.los.application.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Input records for application use-cases (web layer maps request DTOs to these). */
public final class Commands {

    private Commands() {
    }

    /** Person details; contains raw PII - never log or audit. */
    public record PersonData(String name, LocalDate dob, String pan, String mobile, String email,
            String employmentType, String employer, BigDecimal monthlyIncome,
            in.secureedge.lending.platform.customer.api.AddressData address) {
        @Override
        public String toString() {
            return "PersonData[masked]";
        }
    }

    public record CreateApplication(String channel, String productCode, String branchCode, BigDecimal requestedAmount,
            int tenureMonths, String purpose, PersonData primaryApplicant) {
    }

    public record UpdateDraft(String productCode, BigDecimal requestedAmount, int tenureMonths, String purpose,
            String employmentType, String employer, BigDecimal monthlyIncome) {
    }

    public record AddApplicant(String role, String relationship, boolean incomeConsidered, PersonData person) {
    }

    public record Cancel(String reasonCode, String remarks) {
    }
}
