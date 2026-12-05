package in.secureedge.lending.los.sanction.repository;

import in.secureedge.lending.los.sanction.model.Sanction;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SanctionRepository extends JpaRepository<Sanction, Long> {

    List<Sanction> findByApplicationIdOrderByIdDesc(Long applicationId);

    Optional<Sanction> findFirstByApplicationIdAndStatusInOrderByIdDesc(Long applicationId, List<Sanction.Status> statuses);

    List<Sanction> findByStatusAndValidTillBefore(Sanction.Status status, LocalDate date);
}
