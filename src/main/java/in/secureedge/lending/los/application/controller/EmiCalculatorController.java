package in.secureedge.lending.los.application.controller;

import in.secureedge.lending.los.application.dto.EmiCalculatorRequest;
import in.secureedge.lending.los.application.dto.EmiCalculatorResponse;
import in.secureedge.lending.platform.common.finance.EmiCalculator;
import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.common.money.Rate;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Public EMI calculator (Blueprint 9.2). Rate-limit at the reverse proxy (see deploy/nginx). */
@RestController
class EmiCalculatorController {

    @PostMapping("/api/v1/los/emi-calculator")
    ApiResponse<EmiCalculatorResponse> calculate(@Valid @RequestBody EmiCalculatorRequest r) {
        Money principal = Money.of(r.principal());
        Money emi = EmiCalculator.emi(principal, new Rate(r.annualRatePercent()), r.tenureMonths(),
                EmiCalculator.EmiRounding.NONE);
        Money interest = EmiCalculator.totalInterest(principal, emi, r.tenureMonths());
        return ApiResponse.ok(new EmiCalculatorResponse(emi.amount(), interest.amount(),
                principal.plus(interest).amount()));
    }
}
