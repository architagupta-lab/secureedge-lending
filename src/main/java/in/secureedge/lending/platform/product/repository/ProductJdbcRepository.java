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

    // ------------------------------------------------------------------ benchmark rates (cfg_benchmark_rate)

    public java.util.Optional<ProductApi.BenchmarkRate> findBenchmarkRate(String benchmark, java.time.LocalDate onDate) {
        return jdbc.query("""
                select id, benchmark, rate, effective_from from cfg_benchmark_rate
                where benchmark = ? and status = 'APPROVED' and effective_from <= ?
                order by effective_from desc, id desc limit 1""",
                (rs, i) -> new ProductApi.BenchmarkRate(rs.getLong(1), rs.getString(2), rs.getBigDecimal(3),
                        rs.getDate(4).toLocalDate()), benchmark, onDate).stream().findFirst();
    }

    public Long insertBenchmarkRate(String benchmark, java.math.BigDecimal rate, java.time.LocalDate effectiveFrom,
            String remarks, Long createdBy) {
        return jdbc.queryForObject("""
                insert into cfg_benchmark_rate (benchmark, rate, effective_from, remarks, status, created_by, created_at)
                values (?, ?, ?, ?, 'PENDING', ?, now()) returning id""", Long.class, benchmark, rate, effectiveFrom,
                remarks, createdBy);
    }

    public java.util.Optional<java.util.Map<String, Object>> lockPendingBenchmarkRate(Long id) {
        return jdbc.queryForList("select * from cfg_benchmark_rate where id = ? and status = 'PENDING' for update", id)
                .stream().findFirst();
    }

    public boolean benchmarkRateExists(String benchmark, java.time.LocalDate effectiveFrom) {
        Long n = jdbc.queryForObject("""
                select count(*) from cfg_benchmark_rate where benchmark = ? and effective_from = ?
                and status in ('PENDING','APPROVED')""", Long.class, benchmark, effectiveFrom);
        return n != null && n > 0;
    }

    public void decideBenchmarkRate(Long id, String status, Long decidedBy) {
        jdbc.update("update cfg_benchmark_rate set status = ?, approved_by = ?, approved_at = now() where id = ?", status,
                decidedBy, id);
    }

    public java.util.Map<String, Object> getBenchmarkRate(Long id) {
        return jdbc.queryForMap("select * from cfg_benchmark_rate where id = ?", id);
    }

    public List<java.util.Map<String, Object>> listBenchmarkRates(String benchmark) {
        return benchmark == null
                ? jdbc.queryForList("select * from cfg_benchmark_rate order by benchmark, effective_from desc, id desc")
                : jdbc.queryForList("select * from cfg_benchmark_rate where benchmark = ? order by effective_from desc, id desc",
                        benchmark);
    }
}
