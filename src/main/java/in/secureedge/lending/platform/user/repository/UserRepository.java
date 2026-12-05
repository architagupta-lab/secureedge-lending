package in.secureedge.lending.platform.user.repository;

import in.secureedge.lending.platform.user.model.User;

import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByUsernameIgnoreCase(String username);

    boolean existsByUsernameIgnoreCase(String username);

    Page<User> findByUsernameContainingIgnoreCaseOrFullNameContainingIgnoreCase(String u, String n, Pageable p);
}
