package in.secureedge.lending.los.documents.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;

/**
 * One checklist row (cfg_document_checklist). product_code null = applies to every product.
 * Product rows are ADDED to the defaults; a product row for the same role + document type overrides
 * the default (e.g. to make it optional for that product). employment_type null = every applicant; a row with an
 * employment type applies only to applicants of that type and overrides the general row of the same scope.
 */
@Getter
@Entity
@Table(name = "cfg_document_checklist")
public class ChecklistItem {

    @Id
    private Long id;

    @Column(name = "product_code")
    private String productCode;

    @Column(name = "applicant_role", nullable = false)
    private String applicantRole;

    @Column(name = "doc_type", nullable = false)
    private String docType;

    @Column(nullable = false)
    private boolean mandatory;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(nullable = false)
    private boolean active;

    @Column(name = "employment_type")
    private String employmentType;

    /** Product-specific beats default; within the same scope, employment-specific beats general. */
    public int specificity() {
        return (productCode != null ? 2 : 0) + (employmentType != null ? 1 : 0);
    }

    public boolean appliesTo(String applicantEmploymentType) {
        return employmentType == null || employmentType.equals(applicantEmploymentType);
    }

    protected ChecklistItem() {
    }
}
