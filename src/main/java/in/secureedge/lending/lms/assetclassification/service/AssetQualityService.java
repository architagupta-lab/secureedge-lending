package in.secureedge.lending.lms.assetclassification.service;

import in.secureedge.lending.lms.assetclassification.repository.AssetQualityJdbcRepository;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi.LoanView;
import in.secureedge.lending.los.credit.api.CreditApi;
import in.secureedge.lending.platform.accounting.api.AccountingApi;
import in.secureedge.lending.platform.accounting.api.AccountingApi.Line;
import in.secureedge.lending.platform.common.finance.AssetClassifier;
import in.secureedge.lending.platform.common.finance.AssetClassifier.Account;
import in.secureedge.lending.platform.common.finance.AssetClassifier.Rule;
import in.secureedge.lending.platform.common.finance.ProvisionCalculator;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Classification (per borrower) and provisioning (per loan, month-end). */
@Service
@RequiredArgsConstructor
public class AssetQualityService implements in.secureedge.lending.lms.assetclassification.api.AssetQualityApi {

    private final LoanAccountApi loans;
    private final CreditApi credit;
    private final AccountingApi accounting;
    private final AssetQualityJdbcRepository assetQualityJdbcRepository;

    public List<Rule> rules() {
        return assetQualityJdbcRepository.findActiveAssetClassRules();
    }

    /** Borrower-level IRACP for one customer (EOD #7, one transaction per borrower). */
    @Override
    @Transactional
    public void classifyBorrower(Long customerId, LocalDate date) {
        List<LoanView> ls = loans.servicedLoansOfCustomer(customerId);
        if (ls.isEmpty()) {
            return;
        }
        var results = AssetClassifier.classifyBorrower(ls.stream()
                .map(l -> new Account(l.id(), l.dpd(), l.assetClass(), l.npaDate(),
                        l.monitoringUntil() != null && date.isBefore(l.monitoringUntil()))).toList(), date, rules());
        for (var r : results) {
            loans.applyClassification(r.id(), r.assetClass(), r.npaDate(), date);
        }
    }

    /** Provision for one loan as of a month-end; GL for the movement against the previous provision. */
    @Transactional
    public void provision(Long loanId, LocalDate asOf) {
        java.util.Objects.requireNonNull(asOf, "provision as-of date");
        LoanView l = loans.find(loanId).orElseThrow();
        if (assetQualityJdbcRepository.countProvisionByLoanAccountIdAndAsOfDate(loanId, asOf) > 0) {
            return; // idempotent
        }
        String cls = l.assetClass();
        Map<String, Object> rate = assetQualityJdbcRepository.getProvisionRateByAssetClass(provisionClass(cls));
        BigDecimal exposure = loans.balances(loanId).principalOutstanding();
        BigDecimal security = credit.collateralValue(l.applicationId());
        var p = ProvisionCalculator.provision(exposure, security, (BigDecimal) rate.get("secured_rate"),
                (BigDecimal) rate.get("unsecured_rate"));
        BigDecimal previous = assetQualityJdbcRepository.getLatestProvision(loanId);
        BigDecimal delta = p.provision().subtract(previous);
        assetQualityJdbcRepository.insertProvision(loanId, asOf, cls, exposure, security, p.securedPortion(), p.unsecuredPortion(), rate.get("secured_rate"),
                rate.get("unsecured_rate"), p.provision(), delta);
        if (delta.signum() != 0) {
            BigDecimal abs = delta.abs();
            accounting.post("PROV-" + l.loanNo() + "-" + asOf, l.branchId(), asOf, delta.signum() > 0
                    ? List.of(Line.dr("PROVISION_EXPENSE", abs), Line.cr("PROVISION_RESERVE", abs))
                    : List.of(Line.dr("PROVISION_RESERVE", abs), Line.cr("PROVISION_EXPENSE", abs)));
        }
    }

    /** SMA classes carry the standard-asset rate. */
    private static String provisionClass(String cls) {
        return cls.startsWith("SMA") ? "STANDARD" : cls;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> portfolio(LocalDate asOf) {
        List<Map<String, Object>> byClass = assetQualityJdbcRepository.findPortfolioSummaryByAssetClass();
        BigDecimal total = byClass.stream().map(m -> (BigDecimal) m.get("principal_outstanding")).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal npa = byClass.stream().filter(m -> AssetClassifier.isNpaClass((String) m.get("asset_class")))
                .map(m -> (BigDecimal) m.get("principal_outstanding")).reduce(BigDecimal.ZERO, BigDecimal::add);
        return Map.of("asOf", asOf, "byClass", byClass, "grossAdvances", total, "grossNpa", npa,
                "grossNpaPct", total.signum() == 0 ? BigDecimal.ZERO
                        : npa.multiply(BigDecimal.valueOf(100)).divide(total, 2, java.math.RoundingMode.HALF_UP));
    }
}
