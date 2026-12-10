package in.secureedge.lending.platform.masters.repository;

import in.secureedge.lending.platform.masters.model.Pincode;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PincodeRepository extends JpaRepository<Pincode, Long> {

    Optional<Pincode> findByPincode(String pincode);

    /** Search by pincode prefix, city or district (case-insensitive) and/or state; inactive rows only when asked. */
    @Query("""
            select p from Pincode p
            where (:q is null or p.pincode like concat(:q, '%') or lower(p.city) like lower(concat(:q, '%'))
                   or lower(p.district) like lower(concat(:q, '%')))
              and (:state is null or p.stateCode = :state)
              and (:includeInactive = true or p.active = true)
            order by p.pincode""")
    List<Pincode> search(@Param("q") String q, @Param("state") String state,
            @Param("includeInactive") boolean includeInactive, Pageable page);
}
