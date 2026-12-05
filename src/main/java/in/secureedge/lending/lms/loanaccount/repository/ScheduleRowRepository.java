package in.secureedge.lending.lms.loanaccount.repository;

import in.secureedge.lending.lms.loanaccount.model.ScheduleRow;

import java.time.LocalDate;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ScheduleRowRepository extends JpaRepository<ScheduleRow, Long> {

    List<ScheduleRow> findByLoanAccountIdAndScheduleVersionOrderByInstallmentNo(Long loanId, int version);

    List<ScheduleRow> findByLoanAccountIdAndScheduleVersionAndDueDateLessThanEqualOrderByInstallmentNo(Long loanId, int version, LocalDate date);
}
