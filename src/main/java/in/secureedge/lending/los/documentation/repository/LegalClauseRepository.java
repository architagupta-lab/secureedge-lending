package in.secureedge.lending.los.documentation.repository;

import in.secureedge.lending.los.documentation.model.LegalClause;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LegalClauseRepository extends JpaRepository<LegalClause, Long> {

    /** The clauses printed in a document, in clause order. */
    List<LegalClause> findByDocumentTypeAndLanguageAndActiveTrueOrderByClauseNo(String documentType, String language);

    Optional<LegalClause> findByDocumentTypeAndLanguageAndClauseNo(String documentType, String language, int clauseNo);

    List<LegalClause> findAllByOrderByDocumentTypeAscLanguageAscClauseNoAsc();

    List<LegalClause> findByDocumentTypeOrderByLanguageAscClauseNoAsc(String documentType);
}
