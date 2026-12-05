package in.secureedge.lending.los.application.api;

import java.math.BigDecimal;
import java.time.LocalDate;

public record ApplicationSummaryDto(Long id, String applicationNo, String channel, Long productId, String productCode,
        Long branchId, Long primaryCustomerId, BigDecimal requestedAmount, int tenureMonths, String purpose,
        String status, LocalDate applicationDate, Long createdBy) {
}
