package in.secureedge.lending.platform.product.repository;

import in.secureedge.lending.platform.product.model.LoanProduct;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface LoanProductRepository extends JpaRepository<LoanProduct, Long> {

    @Query("""
            select p from LoanProduct p
            where p.code = :code and p.active = true
              and p.effectiveFrom <= :onDate and (p.effectiveTo is null or p.effectiveTo >= :onDate)
            order by p.effectiveFrom desc
            limit 1""")
    Optional<LoanProduct> findEffective(String code, LocalDate onDate);

    List<LoanProduct> findAllByOrderByCodeAscEffectiveFromDesc();

    boolean existsByCodeAndEffectiveFrom(String code, LocalDate effectiveFrom);

    boolean existsByCode(String code);
}
