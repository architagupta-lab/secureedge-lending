package in.secureedge.lending.los.sanction.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface SanctionApi {

    /** The ACTIVE (or customer-ACCEPTED) sanction of the application - the locked terms. */
    Optional<SanctionTerms> currentSanction(Long applicationId);

    /** Customer accepted the KFS: ACTIVE -> ACCEPTED (no longer expires, no longer revisable). */
    void markAccepted(Long applicationId);

    /** Clears an OPEN condition of the current sanction (pre-disbursal checklist). */
    void clearCondition(Long applicationId, Long conditionId, Long userId, String remarks);

    record SanctionTerms(Long sanctionId, String sanctionNo, BigDecimal amount, BigDecimal roi, int tenureMonths,
            BigDecimal emi, BigDecimal processingFee, BigDecimal feeGst, LocalDate validTill, String status,
            List<Condition> conditions) {
    }

    record Condition(Long id, String text, String type, String status) {
    }
}
