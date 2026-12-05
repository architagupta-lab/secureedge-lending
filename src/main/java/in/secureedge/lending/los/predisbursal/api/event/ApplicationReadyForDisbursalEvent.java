package in.secureedge.lending.los.predisbursal.api.event;

import java.math.BigDecimal;

/**
 * LOS -> LMS handoff (Blueprint 2, 11.2). Carries the locked terms and references only - never account
 * numbers or other PII, because events are persisted in the event publication registry. LMS reads the
 * beneficiary account through KycApi and the mandate through DocumentationApi.
 */
public record ApplicationReadyForDisbursalEvent(Long applicationId, String applicationNo, Long customerId,
        Long branchId, Long productId, String productCode, Long sanctionId, String sanctionNo, BigDecimal amount,
        BigDecimal roi, int tenureMonths, BigDecimal emi, BigDecimal processingFee, BigDecimal feeGst,
        String mandateType, String umrn) {
}
