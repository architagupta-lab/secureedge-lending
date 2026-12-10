package in.secureedge.lending.los.documentation.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;

/**
 * One numbered clause of the bank's legal text printed in the loan agreement or the DP note (cfg_legal_clause, task 36).
 * Written only when a config change (type LEGAL_CLAUSE) is approved by a second admin. {@code legalRef} is the legal
 * team's approval reference; {@code PLACEHOLDER} marks sample text that must still be replaced.
 */
@Getter
@Entity
@Table(name = "cfg_legal_clause")
public class LegalClause extends AuditableEntity {

    public static final String PLACEHOLDER = "PLACEHOLDER";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "document_type", nullable = false, updatable = false)
    private String documentType;

    @Column(nullable = false, updatable = false)
    private String language;

    @Column(name = "clause_no", nullable = false, updatable = false)
    private int clauseNo;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false)
    private String body;

    @Column(name = "legal_ref", nullable = false)
    private String legalRef;

    @Column(nullable = false)
    private boolean active;

    protected LegalClause() {
    }

    public LegalClause(String documentType, String language, int clauseNo, String title, String body, String legalRef) {
        this.documentType = documentType;
        this.language = language;
        this.clauseNo = clauseNo;
        revise(title, body, legalRef);
    }

    /** New approved wording; re-activates a withdrawn clause. */
    public final void revise(String newTitle, String newBody, String newLegalRef) {
        this.title = newTitle;
        this.body = newBody;
        this.legalRef = newLegalRef;
        this.active = true;
    }

    public void withdraw() {
        this.active = false;
    }

    public boolean placeholder() {
        return PLACEHOLDER.equals(legalRef);
    }
}
