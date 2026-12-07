package in.secureedge.lending.platform.product.repository;

import in.secureedge.lending.platform.product.api.ProductApi;
import in.secureedge.lending.platform.product.api.ProductApi.ChargeDto;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of ProductService: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class ProductJdbcRepository {

    private final JdbcTemplate jdbc;

    public List<ProductApi.ChargeDto> findActiveCharge(String productCode, String chargeCode) {
        return jdbc.query("""
                select charge_code, calc_type, value, min_amount, max_amount, gst_applicable from cfg_product_charge
                where product_code = ? and charge_code = ? and active""",
                        (rs, i) -> new ChargeDto(rs.getString(1), rs.getString(2), rs.getBigDecimal(3), rs.getBigDecimal(4),
                        rs.getBigDecimal(5), rs.getBoolean(6)), productCode, chargeCode);
    }
}
