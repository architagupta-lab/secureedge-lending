package in.secureedge.lending.platform.user.repository;

import in.secureedge.lending.platform.user.model.User;

import java.time.Instant;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByUsernameIgnoreCase(String username);

    boolean existsByUsernameIgnoreCase(String username);

    /**
     * Login bookkeeping without touching the row version: two logins of the same user at the same moment must both succeed
     * (the versioned entity update made one of them fail with "Record was changed by another user").
     */
    @Modifying
    @Query("update User u set u.failedAttempts = 0, u.lockedUntil = null, u.lastLoginAt = :now where u.id = :id")
    int recordSuccessfulLogin(@Param("id") Long id, @Param("now") Instant now);

    Page<User> findByUsernameContainingIgnoreCaseOrFullNameContainingIgnoreCase(String u, String n, Pageable p);
}
