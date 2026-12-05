package in.secureedge.lending.lms.assetclassification.service;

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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Classification (per borrower) and provisioning (per loan, month-end). */
@Service
@RequiredArgsConstructor
public class AssetQualityService {

    private final LoanAccountApi loans;
    private final CreditApi credit;
    private final AccountingApi accounting;
    private final JdbcTemplate jdbc;

    public List<Rule> rules() {
        return jdbc.query("select kind, asset_class, from_value, to_value from cfg_asset_class_rule where active order by kind, from_value",
                (rs, i) -> new Rule(rs.getString(1), rs.getString(2), rs.getInt(3), (Integer) rs.getObject(4)));
    }

    /** Borrower-level IRACP for one customer (EOD #7, one transaction per borrower). */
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
        if (jdbc.queryForObject("select count(*) from lms_provision where loan_account_id = ? and as_of_date = ?",
                Long.class, loanId, asOf) > 0) {
            return; // idempotent
        }
        String cls = l.assetClass();
        Map<String, Object> rate = jdbc.queryForMap(
                "select secured_rate, unsecured_rate from cfg_provision_rate where asset_class = ?", provisionClass(cls));
        BigDecimal exposure = loans.balances(loanId).principalOutstanding();
        BigDecimal security = credit.collateralValue(l.applicationId());
        var p = ProvisionCalculator.provision(exposure, security, (BigDecimal) rate.get("secured_rate"),
                (BigDecimal) rate.get("unsecured_rate"));
        BigDecimal previous = jdbc.queryForObject("""
                select coalesce((select provision from lms_provision where loan_account_id = ? order by as_of_date desc limit 1), 0)""",
                BigDecimal.class, loanId);
        BigDecimal delta = p.provision().subtract(previous);
        jdbc.update("""
                insert into lms_provision (loan_account_id, as_of_date, asset_class, exposure, security_value, secured_portion,
                  unsecured_portion, secured_rate, unsecured_rate, provision, movement)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", loanId, asOf, cls, exposure, security, p.securedPortion(),
                p.unsecuredPortion(), rate.get("secured_rate"), rate.get("unsecured_rate"), p.provision(), delta);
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
        List<Map<String, Object>> byClass = jdbc.queryForList("""
                select l.asset_class, count(*) as loans,
                       coalesce(sum((select coalesce(sum(case when e.dr_cr='DR' then e.amount else -e.amount end), 0)
                                     from lms_ledger_entry e where e.loan_account_id = l.id and e.component = 'PRINCIPAL')), 0) as principal_outstanding,
                       coalesce(sum((select p.provision from lms_provision p where p.loan_account_id = l.id
                                     order by p.as_of_date desc limit 1)), 0) as provision
                from lms_loan_account l where l.status in ('ACTIVE','OVERDUE','NPA','RESTRUCTURED')
                group by l.asset_class order by min(case l.asset_class when 'STANDARD' then 0 when 'SMA_0' then 1
                  when 'SMA_1' then 2 when 'SMA_2' then 3 when 'SUB_STANDARD' then 4 when 'DOUBTFUL_1' then 5
                  when 'DOUBTFUL_2' then 6 when 'DOUBTFUL_3' then 7 else 8 end)""");
        BigDecimal total = byClass.stream().map(m -> (BigDecimal) m.get("principal_outstanding")).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal npa = byClass.stream().filter(m -> AssetClassifier.isNpaClass((String) m.get("asset_class")))
                .map(m -> (BigDecimal) m.get("principal_outstanding")).reduce(BigDecimal.ZERO, BigDecimal::add);
        return Map.of("asOf", asOf, "byClass", byClass, "grossAdvances", total, "grossNpa", npa,
                "grossNpaPct", total.signum() == 0 ? BigDecimal.ZERO
                        : npa.multiply(BigDecimal.valueOf(100)).divide(total, 2, java.math.RoundingMode.HALF_UP));
    }
}
