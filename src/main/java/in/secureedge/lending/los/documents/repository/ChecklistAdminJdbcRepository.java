package in.secureedge.lending.los.documents.repository;

import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** SQL for the admin APIs on cfg_document_checklist (the read path used by document collection is the ChecklistItem entity). */
@Repository
@RequiredArgsConstructor
public class ChecklistAdminJdbcRepository {

    /**
     * One checklist row, active or not. {@code productCode} null = default for every product; {@code employmentType}
     * null = every applicant.
     */
    public record Item(Long id, String productCode, String applicantRole, String docType, boolean mandatory, int sortOrder,
            boolean active, String employmentType) {
    }

    private static final String SELECT = """
            select id, product_code, applicant_role, doc_type, mandatory, sort_order, active, employment_type
            from cfg_document_checklist""";

    private static final RowMapper<Item> MAPPER = (rs, i) -> new Item(rs.getLong(1), rs.getString(2), rs.getString(3),
            rs.getString(4), rs.getBoolean(5), rs.getInt(6), rs.getBoolean(7), rs.getString(8));

    private final JdbcTemplate jdbc;

    public List<Item> findByProduct(String productCode) {
        return jdbc.query(SELECT + " where product_code = ? order by applicant_role, sort_order, doc_type", MAPPER, productCode);
    }

    public List<Item> findDefaults() {
        return jdbc.query(SELECT + " where product_code is null order by applicant_role, sort_order, doc_type", MAPPER);
    }

    public Optional<Item> find(String productCode, String applicantRole, String docType, String employmentType) {
        return jdbc.query(SELECT + " where product_code = ? and applicant_role = ? and doc_type = ?"
                + " and employment_type is not distinct from ?", MAPPER, productCode, applicantRole, docType, employmentType)
                .stream().findFirst();
    }

    public Long insert(String productCode, String applicantRole, String docType, boolean mandatory, int sortOrder,
            String employmentType) {
        return jdbc.queryForObject("""
                insert into cfg_document_checklist (product_code, applicant_role, doc_type, mandatory, sort_order, active,
                                                    employment_type)
                values (?, ?, ?, ?, ?, true, ?) returning id""", Long.class, productCode, applicantRole, docType, mandatory,
                sortOrder, employmentType);
    }

    /** Updates and re-activates the row. */
    public int update(Long id, boolean mandatory, int sortOrder) {
        return jdbc.update("update cfg_document_checklist set mandatory = ?, sort_order = ?, active = true where id = ?", mandatory,
                sortOrder, id);
    }

    public int deactivate(Long id) {
        return jdbc.update("update cfg_document_checklist set active = false where id = ?", id);
    }
}
