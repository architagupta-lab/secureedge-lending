package in.secureedge.lending.platform.security.repository;

import in.secureedge.lending.platform.security.model.LoginChallenge;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface LoginChallengeRepository extends JpaRepository<LoginChallenge, Long> {

    /** Locked for the transaction: parallel guesses on one challenge are counted one after the other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<LoginChallenge> findByTokenHash(String tokenHash);
}
