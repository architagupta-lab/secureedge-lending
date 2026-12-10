package in.secureedge.lending.platform.product.repository;

import in.secureedge.lending.platform.product.api.ProductApi.ChargeTypeDto;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** SQL for the charge master (cfg_charge_type) and the schedule of charges of a product. */
@Repository
@RequiredArgsConstructor
public class ChargeTypeJdbcRepository {

    private static final String COLUMNS = """
            code, name, description, levy_point, document_type, free_per_year, manual_allowed, gst_default, active""";
    private static final RowMapper<ChargeTypeDto> MAPPER = (rs, i) -> new ChargeTypeDto(rs.getString("code"), rs.getString("name"),
            rs.getString("description"), rs.getString("levy_point"), rs.getString("document_type"),
            (Integer) rs.getObject("free_per_year"), rs.getBoolean("manual_allowed"), rs.getBoolean("gst_default"),
            rs.getBoolean("active"));

    private final JdbcTemplate jdbc;

    public List<ChargeTypeDto> findAll() {
        return jdbc.query("select " + COLUMNS + " from cfg_charge_type order by levy_point, code", MAPPER);
    }

    public Optional<ChargeTypeDto> find(String code) {
        return jdbc.query("select " + COLUMNS + " from cfg_charge_type where code = ?", MAPPER, code).stream().findFirst();
    }

    public Optional<ChargeTypeDto> findActiveForDocument(String documentType) {
        return jdbc.query("select " + COLUMNS + " from cfg_charge_type where document_type = ? and active", MAPPER, documentType)
                .stream().findFirst();
    }

    public List<String> activeCodesAt(String levyPoint) {
        return jdbc.queryForList("select code from cfg_charge_type where levy_point = ? and active order by code", String.class,
                levyPoint);
    }

    public void insert(ChargeTypeDto t) {
        jdbc.update("""
                insert into cfg_charge_type (code, name, description, levy_point, document_type, free_per_year, manual_allowed,
                  gst_default, active) values (?, ?, ?, ?, ?, ?, ?, ?, true)""", t.code(), t.name(), t.description(),
                t.levyPoint(), t.documentType(), t.freePerYear(), t.manualAllowed(), t.gstDefault());
    }

    public void update(ChargeTypeDto t) {
        jdbc.update("""
                update cfg_charge_type set name = ?, description = ?, levy_point = ?, document_type = ?, free_per_year = ?,
                  manual_allowed = ?, gst_default = ?, active = true, updated_at = now() where code = ?""", t.name(),
                t.description(), t.levyPoint(), t.documentType(), t.freePerYear(), t.manualAllowed(), t.gstDefault(), t.code());
    }

    public void deactivate(String code) {
        jdbc.update("update cfg_charge_type set active = false, updated_at = now() where code = ?", code);
    }

    public boolean documentTypeTakenByOther(String documentType, String code) {
        Long n = jdbc.queryForObject("""
                select count(*) from cfg_charge_type where document_type = ? and active and code <> ?""", Long.class,
                documentType, code);
        return n != null && n > 0;
    }

    /** The product's active charges with their master data - what the customer is told (KFS, branch notice board). */
    public List<Map<String, Object>> scheduleOfCharges(String productCode) {
        return jdbc.queryForList("""
                select t.code as charge_code, t.name, t.description, t.levy_point, t.document_type, t.free_per_year,
                       pc.calc_type, pc.value, pc.min_amount, pc.max_amount, pc.gst_applicable
                from cfg_product_charge pc join cfg_charge_type t on t.code = pc.charge_code
                where pc.product_code = ? and pc.active and t.active
                order by t.levy_point, t.code""", productCode);
    }
}
