package in.secureedge.lending.los.documentation.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.Set;
import lombok.Getter;

/**
 * The customer's language for documents and SMS on one application (los_language_preference, task 36).
 * No row = English. Hindi gives a Hindi KFS (beside the English master copy) and Hindi SMS where a Hindi template exists.
 */
@Getter
@Entity
@Table(name = "los_language_preference")
public class LanguagePreference extends AuditableEntity {

    public static final String ENGLISH = "en";
    public static final String HINDI = "hi";
    public static final Set<String> SUPPORTED = Set.of(ENGLISH, HINDI);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "application_id", nullable = false, updatable = false)
    private Long applicationId;

    @Column(nullable = false)
    private String language;

    private String remarks;

    protected LanguagePreference() {
    }

    public LanguagePreference(Long applicationId, String language, String remarks) {
        this.applicationId = applicationId;
        change(language, remarks);
    }

    public final void change(String newLanguage, String newRemarks) {
        this.language = newLanguage;
        this.remarks = newRemarks;
    }
}
