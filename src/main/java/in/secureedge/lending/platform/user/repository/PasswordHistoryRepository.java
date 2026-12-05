package in.secureedge.lending.platform.user.repository;

import in.secureedge.lending.platform.user.model.PasswordHistory;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PasswordHistoryRepository extends JpaRepository<PasswordHistory, Long> {

    List<PasswordHistory> findTop5ByUserIdOrderByChangedAtDesc(Long userId);
}
