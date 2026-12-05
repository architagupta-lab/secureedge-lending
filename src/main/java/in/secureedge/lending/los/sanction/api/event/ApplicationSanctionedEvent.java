package in.secureedge.lending.los.sanction.api.event;

import java.math.BigDecimal;

/** Published on sanction and on every re-sanction (resanction = true). Drives KFS generation (stage 7). */
public record ApplicationSanctionedEvent(Long applicationId, Long sanctionId, String sanctionNo, BigDecimal amount,
        BigDecimal roi, int tenureMonths, BigDecimal emi, boolean resanction) {
}
