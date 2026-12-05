package in.secureedge.lending.los.application.dto;

import java.math.BigDecimal;

public record EmiCalculatorResponse(BigDecimal emi, BigDecimal totalInterest, BigDecimal totalPayable) {
}
