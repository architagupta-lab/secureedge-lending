package in.secureedge.lending.platform.user.repository;

import in.secureedge.lending.platform.user.model.Role;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RoleRepository extends JpaRepository<Role, Long> {

    List<Role> findByCodeIn(Collection<String> codes);

    List<Role> findAllByOrderByCode();
}
