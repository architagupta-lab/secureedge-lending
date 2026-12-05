package in.secureedge.lending.los.underwriting.repository;

import in.secureedge.lending.los.underwriting.model.AppraisalNote;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AppraisalNoteRepository extends JpaRepository<AppraisalNote, Long> {

    java.util.Optional<AppraisalNote> findFirstByApplicationIdOrderByIdDesc(Long applicationId);
}
