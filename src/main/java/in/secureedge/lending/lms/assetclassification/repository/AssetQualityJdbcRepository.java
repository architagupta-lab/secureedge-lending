package in.secureedge.lending.lms.assetclassification.repository;

import in.secureedge.lending.platform.common.finance.AssetClassifier;
import in.secureedge.lending.platform.common.finance.AssetClassifier.Rule;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of AssetQualityJobs, AssetQualityService: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class AssetQualityJdbcRepository {

    private final JdbcTemplate jdbc;

    public Long countProvisioningRunsBetween(LocalDate prevEnd, LocalDate businessDate) {
        return jdbc.queryForObject("""
                        select count(*) from bat_job_run where job_name = 'ProvisioningJob'
                        and business_date >= ? and business_date < ? and status like 'COMPLETED%'""", Long.class, prevEnd, businessDate);
    }

    public Long countSuccessfulDisbursalsUpTo(LocalDate prevEnd) {
        return jdbc.queryForObject("select count(*) from lms_disbursal where status = 'SUCCESS' and value_date <= ?", Long.class, prevEnd);
    }

    public List<AssetClassifier.Rule> findActiveAssetClassRules() {
        return jdbc.query("select kind, asset_class, from_value, to_value from cfg_asset_class_rule where active order by kind, from_value",
                (rs, i) -> new Rule(rs.getString(1), rs.getString(2), rs.getInt(3), (Integer) rs.getObject(4)));
    }

    public Long countProvisionByLoanAccountIdAndAsOfDate(Long loanId, LocalDate asOf) {
        return jdbc.queryForObject("select count(*) from lms_provision where loan_account_id = ? and as_of_date = ?", Long.class, loanId, asOf);
    }

    public Map<String, Object> getProvisionRateByAssetClass(String assetClass) {
        return jdbc.queryForMap("select secured_rate, unsecured_rate from cfg_provision_rate where asset_class = ?", assetClass);
    }

    public BigDecimal getLatestProvision(Long loanId) {
        return jdbc.queryForObject("""
                select coalesce((select provision from lms_provision where loan_account_id = ? order by as_of_date desc limit 1), 0)""", BigDecimal.class,
                        loanId);
    }

    public int insertProvision(Long loanId, LocalDate asOf, String cls, BigDecimal exposure, BigDecimal security, BigDecimal securedPortion,
            BigDecimal unsecuredPortion, Object securedRate, Object unsecuredRate, BigDecimal provision, BigDecimal delta) {
        return jdbc.update("""
                insert into lms_provision (loan_account_id, as_of_date, asset_class, exposure, security_value, secured_portion,
                  unsecured_portion, secured_rate, unsecured_rate, provision, movement)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", loanId, asOf, cls, exposure, security, securedPortion, unsecuredPortion, securedRate,
                        unsecuredRate, provision, delta);
    }

    public List<Map<String, Object>> findPortfolioSummaryByAssetClass() {
        return jdbc.queryForList("""
                select l.asset_class, count(*) as loans,
                       coalesce(sum((select coalesce(sum(case when e.dr_cr='DR' then e.amount else -e.amount end), 0)
                                     from lms_ledger_entry e where e.loan_account_id = l.id and e.component = 'PRINCIPAL')), 0) as principal_outstanding,
                       coalesce(sum((select p.provision from lms_provision p where p.loan_account_id = l.id
                                     order by p.as_of_date desc limit 1)), 0) as provision
                from lms_loan_account l where l.status in ('ACTIVE','OVERDUE','NPA','RESTRUCTURED')
                group by l.asset_class order by min(case l.asset_class when 'STANDARD' then 0 when 'SMA_0' then 1
                  when 'SMA_1' then 2 when 'SMA_2' then 3 when 'SUB_STANDARD' then 4 when 'DOUBTFUL_1' then 5
                  when 'DOUBTFUL_2' then 6 when 'DOUBTFUL_3' then 7 else 8 end)""");
    }
}
