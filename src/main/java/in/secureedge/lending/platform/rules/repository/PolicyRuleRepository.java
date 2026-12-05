package in.secureedge.lending.platform.rules.repository;

import in.secureedge.lending.platform.rules.model.PolicyRule;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PolicyRuleRepository extends JpaRepository<PolicyRule, Long> {

    @Query("""
            select r from PolicyRule r where r.active = true and r.effectiveFrom <= :onDate
              and (r.productCode is null or r.productCode = :product)
            order by r.ruleCode, r.ruleVersion desc""")
    List<PolicyRule> findCandidates(String product, LocalDate onDate);

    List<PolicyRule> findAllByOrderByRuleCodeAscProductCodeAscRuleVersionDesc();

    @Query("select max(r.ruleVersion) from PolicyRule r where r.ruleCode = :code and "
            + "((:product is null and r.productCode is null) or r.productCode = :product)")
    Optional<Integer> maxVersion(String code, String product);
}
