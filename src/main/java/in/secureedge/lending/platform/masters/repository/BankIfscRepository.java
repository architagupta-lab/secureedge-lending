package in.secureedge.lending.platform.masters.repository;

import in.secureedge.lending.platform.masters.model.BankIfsc;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BankIfscRepository extends JpaRepository<BankIfsc, Long> {

    Optional<BankIfsc> findByIfsc(String ifsc);

    /** Search by bank (code or name prefix) and/or city / branch name prefix. */
    @Query("""
            select i from BankIfsc i
            where i.active = true
              and (:bank is null or i.bankCode = upper(:bank) or lower(i.bankName) like lower(concat(:bank, '%')))
              and (:place is null or lower(i.city) like lower(concat(:place, '%'))
                   or lower(i.branchName) like lower(concat(:place, '%')))
            order by i.bankName, i.city, i.branchName""")
    List<BankIfsc> search(@Param("bank") String bank, @Param("place") String place, Pageable page);
}
