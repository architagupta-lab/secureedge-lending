package in.secureedge.lending.platform.security.repository;

import in.secureedge.lending.platform.security.model.UserSession;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface UserSessionRepository extends JpaRepository<UserSession, Long> {

    /** Sessions of the user that are not revoked and had activity after {@code cutoff}, oldest activity first. */
    @Query("select s from UserSession s where s.userId = :userId and s.revokedAt is null and s.lastActivityAt > :cutoff "
            + "order by s.lastActivityAt asc, s.id asc")
    List<UserSession> findActive(Long userId, Instant cutoff);

    @Modifying
    @Query("update UserSession s set s.revokedAt = :now, s.revokeReason = :reason where s.userId = :userId and s.revokedAt is null")
    int revokeAllForUser(Long userId, Instant now, String reason);
}
