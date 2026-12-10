package in.secureedge.lending.platform.workflow.repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** SQL for the admin APIs on cfg_delegation_matrix (the read path used by approvals is DelegationRuleRepository). */
@Repository
@RequiredArgsConstructor
public class DelegationAdminJdbcRepository {

    /** One matrix row, active or not. */
    public record Rule(Long id, String productCode, String roleCode, String branchType, BigDecimal maxAmount,
            int maxDeviationLevel, int rank, boolean active) {
    }

    private static final String SELECT = """
            select id, product_code, role_code, branch_type, max_amount, max_deviation_level, rank, active
            from cfg_delegation_matrix""";

    private static final RowMapper<Rule> MAPPER = (rs, i) -> new Rule(rs.getLong(1), rs.getString(2), rs.getString(3),
            rs.getString(4), rs.getBigDecimal(5), rs.getInt(6), rs.getInt(7), rs.getBoolean(8));

    private final JdbcTemplate jdbc;

    public List<Rule> findAll() {
        return jdbc.query(SELECT + " order by coalesce(product_code, ''), rank, id", MAPPER);
    }

    public Optional<Rule> find(Long id) {
        return jdbc.query(SELECT + " where id = ?", MAPPER, id).stream().findFirst();
    }

    /** Active rows of one product, or of the defaults when {@code productCode} is null. */
    public List<Rule> findActiveInScope(String productCode) {
        return jdbc.query(SELECT + " where active and product_code is not distinct from ? order by rank, id", MAPPER, productCode);
    }

    public Long insert(String productCode, String roleCode, String branchType, BigDecimal maxAmount, int level, int rank) {
        return jdbc.queryForObject("""
                insert into cfg_delegation_matrix (product_code, role_code, branch_type, max_amount, max_deviation_level, rank, active)
                values (?, ?, ?, ?, ?, ?, true) returning id""", Long.class, productCode, roleCode, branchType, maxAmount, level, rank);
    }

    /** Updates and re-activates the row. */
    public int update(Long id, String roleCode, String branchType, BigDecimal maxAmount, int level, int rank) {
        return jdbc.update("""
                update cfg_delegation_matrix set role_code = ?, branch_type = ?, max_amount = ?, max_deviation_level = ?,
                       rank = ?, active = true where id = ?""", roleCode, branchType, maxAmount, level, rank, id);
    }

    public int deactivate(Long id) {
        return jdbc.update("update cfg_delegation_matrix set active = false where id = ?", id);
    }

    public int countRole(String roleCode) {
        Integer n = jdbc.queryForObject("select count(*) from sec_role where code = ?", Integer.class, roleCode);
        return n == null ? 0 : n;
    }

    public int countProduct(String productCode) {
        Integer n = jdbc.queryForObject("select count(*) from cfg_loan_product where code = ?", Integer.class, productCode);
        return n == null ? 0 : n;
    }
}
