package in.secureedge.lending.los.credit.repository;

import in.secureedge.lending.los.credit.model.BureauReportRecord;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface BureauReportRepository extends JpaRepository<BureauReportRecord, Long> {
    List<BureauReportRecord> findByApplicationIdOrderByIdDesc(Long applicationId);

    /** Latest usable original report for this customer still within validity (any application). */
    @Query("""
            select r from BureauReportRecord r
            where r.customerId = :customerId and r.outcome <> 'ERROR' and r.reusedFromId is null
              and r.validTill >= :onDate
            order by r.id desc limit 1""")
    Optional<BureauReportRecord> findReusable(Long customerId, LocalDate onDate);
}
