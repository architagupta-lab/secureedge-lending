package in.secureedge.lending.platform.product.repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** SQL for the admin APIs on cfg_product_charge (the read path used by fee calculation is ProductJdbcRepository). */
@Repository
@RequiredArgsConstructor
public class ProductChargeAdminJdbcRepository {

    /** One charge row, active or not. */
    public record Charge(Long id, String productCode, String chargeCode, String calcType, BigDecimal value, BigDecimal minAmount,
            BigDecimal maxAmount, boolean gstApplicable, boolean active) {
    }

    private static final String SELECT = """
            select id, product_code, charge_code, calc_type, value, min_amount, max_amount, gst_applicable, active
            from cfg_product_charge""";

    private static final RowMapper<Charge> MAPPER = (rs, i) -> new Charge(rs.getLong(1), rs.getString(2), rs.getString(3),
            rs.getString(4), rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBoolean(8), rs.getBoolean(9));

    private final JdbcTemplate jdbc;

    public List<Charge> findByProduct(String productCode) {
        return jdbc.query(SELECT + " where product_code = ? order by charge_code", MAPPER, productCode);
    }

    public Optional<Charge> find(String productCode, String chargeCode) {
        return jdbc.query(SELECT + " where product_code = ? and charge_code = ?", MAPPER, productCode, chargeCode).stream().findFirst();
    }

    public Long insert(String productCode, String chargeCode, String calcType, BigDecimal value, BigDecimal min, BigDecimal max,
            boolean gst) {
        return jdbc.queryForObject("""
                insert into cfg_product_charge (product_code, charge_code, calc_type, value, min_amount, max_amount, gst_applicable, active)
                values (?, ?, ?, ?, ?, ?, ?, true) returning id""", Long.class, productCode, chargeCode, calcType, value, min, max, gst);
    }

    /** Updates and re-activates the charge. */
    public int update(Long id, String calcType, BigDecimal value, BigDecimal min, BigDecimal max, boolean gst) {
        return jdbc.update("""
                update cfg_product_charge set calc_type = ?, value = ?, min_amount = ?, max_amount = ?, gst_applicable = ?, active = true
                where id = ?""", calcType, value, min, max, gst, id);
    }

    public int deactivate(Long id) {
        return jdbc.update("update cfg_product_charge set active = false where id = ?", id);
    }
}
