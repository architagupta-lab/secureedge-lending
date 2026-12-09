package in.secureedge.lending.los.documentation.repository;

import in.secureedge.lending.los.documentation.model.LanguagePreference;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LanguagePreferenceRepository extends JpaRepository<LanguagePreference, Long> {

    Optional<LanguagePreference> findByApplicationId(Long applicationId);
}
