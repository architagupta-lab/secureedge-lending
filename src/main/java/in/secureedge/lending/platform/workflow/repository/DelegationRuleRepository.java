package in.secureedge.lending.platform.workflow.repository;

import in.secureedge.lending.platform.workflow.model.DelegationRule;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface DelegationRuleRepository extends JpaRepository<DelegationRule, Long> {

    /** Rows for the product, falling back to defaults (product_code null) when the product has none. */
    @Query("""
            select d from DelegationRule d where d.active = true and (d.productCode = :product or
              (d.productCode is null and not exists (select 1 from DelegationRule p where p.active = true and p.productCode = :product)))
            order by d.rank""")
    List<DelegationRule> findForProduct(String product);
}
