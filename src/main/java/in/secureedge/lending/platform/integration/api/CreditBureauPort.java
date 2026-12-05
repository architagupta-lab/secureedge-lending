package in.secureedge.lending.platform.integration.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Consumer credit report (CIBIL / Experian / Equifax / CRIF - Blueprint 11). One adapter per bureau
 * behind this port; business code sees only the parsed report.
 */
public interface CreditBureauPort {

    BureauReport pullConsumerReport(BureauRequest request);

    /** Unmasked identity - never log this object. */
    record BureauRequest(String name, LocalDate dob, String pan, String mobile, String referenceId) {
        @Override
        public String toString() {
            return "BureauRequest[ref=" + referenceId + "]";
        }
    }

    /**
     * @param outcome  HIT, NO_HIT (new to credit) or ERROR
     * @param rawJson  vendor response as received (stored encrypted, never logged unmasked)
     */
    record BureauReport(String bureau, String outcome, Integer score, List<Account> accounts, int enquiriesLast6Months,
            String vendorRef, Long apiLogId, String rawJson, String message) {
    }

    /** @param status ACTIVE, CLOSED, WRITTEN_OFF, SETTLED */
    record Account(String lender, String loanType, String status, BigDecimal emi, BigDecimal outstanding,
            int maxDpdLast12Months, LocalDate openedOn) {
    }
}
