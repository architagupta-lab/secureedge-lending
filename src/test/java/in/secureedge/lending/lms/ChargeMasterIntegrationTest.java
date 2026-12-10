package in.secureedge.lending.lms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.integration.api.OutboxApi;
import in.secureedge.lending.platform.integration.client.esign.MockEsignAdapter;
import in.secureedge.lending.platform.integration.client.sms.MockSmsAdapter;
import in.secureedge.lending.support.LosJourney;
import in.secureedge.lending.support.LosJourney.NewApp;
import in.secureedge.lending.support.PostgresIntegrationTest;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** Task 32 - charge master, schedule of charges, manual charges, document copies and automatic levy points. */
@TestPropertySource(properties = "secureedge.scheduling.enabled=false")
class ChargeMasterIntegrationTest extends PostgresIntegrationTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockSmsAdapter sms;
    @Autowired MockEsignAdapter esign;
    @Autowired OutboxApi outbox;
    @Autowired BusinessDateService businessDate;

    @Test
    void chargeMasterIsMakerCheckedAndGuardsProductCharges() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        String admin = j.login("admin");
        long ho = jdbc.queryForObject("select id from mst_branch where code = 'HO001'", Long.class);
        String admin2 = j.newUser("ADMIN", "HO001", ho);
        String ops = j.login("ops");

        JsonNode types = j.body(mvc.perform(get("/api/v1/admin/charge-types").header("Authorization", admin)).andExpect(status().isOk()));
        JsonNode soa = find(types.at("/data"), "code", "SOA_CHARGE");
        assertThat(soa.get("levyPoint").asText()).isEqualTo("DOCUMENT_ISSUE");
        assertThat(soa.get("freePerYear").asInt()).isEqualTo(2);

        JsonNode sched = j.body(mvc.perform(get("/api/v1/products/PL_SALARIED/schedule-of-charges").header("Authorization", ops))
                .andExpect(status().isOk()));
        assertThat(find(sched.at("/data/charges"), "charge_code", "DUE_DATE_CHANGE_CHARGE").get("value").decimalValue())
                .isEqualByComparingTo("500");
        mvc.perform(get("/api/v1/products/NOPE/schedule-of-charges").header("Authorization", ops)).andExpect(status().isNotFound());

        // a system charge cannot be moved to another levy point
        mvc.perform(put("/api/v1/admin/charge-types/PENAL_CHARGE").header("Authorization", admin).contentType(JSON)
                .content("{\"name\":\"Penal\",\"levyPoint\":\"MANUAL\",\"reason\":\"Testing the guard\"}"))
                .andExpect(jsonPath("$.code").value("CHT-105"));
        // a document charge needs its document type and free quota
        mvc.perform(put("/api/v1/admin/charge-types/XDOC_FEE").header("Authorization", admin).contentType(JSON)
                .content("{\"name\":\"Doc\",\"levyPoint\":\"DOCUMENT_ISSUE\",\"reason\":\"Testing the guard\"}"))
                .andExpect(jsonPath("$.code").value("CHT-104"));

        // new manual charge: PENDING until a second admin approves it
        String code = "TEST_FEE_" + System.nanoTime() % 100000;
        long change = j.body(mvc.perform(put("/api/v1/admin/charge-types/" + code).header("Authorization", admin).contentType(JSON)
                .content("{\"name\":\"Courier charge\",\"levyPoint\":\"MANUAL\",\"manualAllowed\":true,\"gstDefault\":true,"
                        + "\"reason\":\"Bank schedule 2027\"}"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value("PENDING"))).at("/data/id").asLong();
        mvc.perform(get("/api/v1/admin/charge-types/" + code).header("Authorization", admin)).andExpect(status().isNotFound());

        // a product charge must use a code from the master
        long plId = jdbc.queryForObject("select id from cfg_loan_product where code = 'PL_SALARIED' order by effective_from desc limit 1",
                Long.class);
        mvc.perform(put("/api/v1/admin/products/" + plId + "/charges/" + code).header("Authorization", admin).contentType(JSON)
                .content("{\"calcType\":\"FLAT\",\"value\":150,\"reason\":\"Courier fee\"}"))
                .andExpect(jsonPath("$.code").value("PCH-107"));

        mvc.perform(post("/api/v1/admin/config-changes/" + change + "/approve").header("Authorization", admin2).contentType(JSON)
                .content("{}")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/admin/charge-types/" + code).header("Authorization", admin))
                .andExpect(jsonPath("$.data.name").value("Courier charge")).andExpect(jsonPath("$.data.manualAllowed").value(true));
        mvc.perform(put("/api/v1/admin/products/" + plId + "/charges/" + code).header("Authorization", admin).contentType(JSON)
                .content("{\"calcType\":\"FLAT\",\"value\":150,\"reason\":\"Courier fee\"}")).andExpect(status().is2xxSuccessful());

        // deactivation is also maker-checked
        long off = j.body(mvc.perform(delete("/api/v1/admin/charge-types/" + code + "?reason=No longer charged")
                .header("Authorization", admin)).andExpect(status().isAccepted())).at("/data/id").asLong();
        mvc.perform(post("/api/v1/admin/config-changes/" + off + "/approve").header("Authorization", admin2).contentType(JSON)
                .content("{}")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/admin/charge-types/" + code).header("Authorization", admin))
                .andExpect(jsonPath("$.data.active").value(false));
    }

    @Test
    void chargesAreLeviedAtDisbursalDueDateChangeDocumentsAndByHand() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        String ops = j.login("ops");
        String accounts = j.login("accounts");
        String bm = j.login("bm");
        long appId = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), LosJourney.pan("4321"));
        j.toCreditAssessment(appId);
        j.completeCredit(appId);
        j.submitUnderwriting(appId, "300000", 36);
        j.sanctionToReady(appId, sms, esign);
        long loanId = j.loanFor(appId);
        String base = "/api/v1/lms/loan-accounts/" + loanId;

        // stamp duty configured for the product for this disbursal only (other tests share the database)
        jdbc.update("""
                insert into cfg_product_charge (product_code, charge_code, calc_type, value, gst_applicable, active)
                values ('PL_SALARIED', 'STAMP_DUTY', 'FLAT', 250, false, true)""");
        try {
            mvc.perform(post(base + "/disbursals").header("Authorization", ops).header("Idempotency-Key", "CM-" + appId)
                    .contentType(JSON).content("{\"mode\":\"NEFT\"}")).andExpect(status().isAccepted());
            drainOutbox(outbox, jdbc);
        } finally {
            jdbc.update("delete from cfg_product_charge where product_code = 'PL_SALARIED' and charge_code = 'STAMP_DUTY'");
        }
        JsonNode stamp = find(charges(j, base, ops), "charge_code", "STAMP_DUTY");
        assertThat(stamp.get("outstanding").decimalValue()).isEqualByComparingTo("250");
        mvc.perform(post(base + "/receipts").header("Authorization", ops).header("Idempotency-Key", "CMR-" + appId)
                .contentType(JSON).content("{\"amount\":250,\"mode\":\"CASH\"}")).andExpect(status().isCreated());

        // due-date change: the fee from the schedule of charges is levied on approval
        long rid = j.body(mvc.perform(post(base + "/due-date-change-requests").header("Authorization", ops).contentType(JSON)
                .content("{\"newEmiDay\":15,\"reason\":\"Salary now credited on the 12th\"}")).andExpect(status().isCreated()))
                .at("/data/id").asLong();
        JsonNode dd = j.body(mvc.perform(post(base + "/due-date-change-requests/" + rid + "/decision").header("Authorization", bm)
                .contentType(JSON).content("{\"action\":\"APPROVE\"}")).andExpect(status().isOk()));
        assertThat(dd.at("/data/feeChargeIds").size()).isEqualTo(1);
        JsonNode ddFee = find(charges(j, base, ops), "charge_code", "DUE_DATE_CHANGE_CHARGE");
        assertThat(ddFee.get("amount").decimalValue()).isEqualByComparingTo("500");
        assertThat(ddFee.get("gst").decimalValue()).isEqualByComparingTo("90");

        // manual charges: list, validation, maker-checker
        JsonNode available = j.body(mvc.perform(get(base + "/charge-requests/available").header("Authorization", ops)));
        assertThat(find(available.at("/data"), "chargeCode", "DOCUMENT_COPY_CHARGE").get("amount").decimalValue())
                .isEqualByComparingTo("500");
        mvc.perform(post(base + "/charge-requests").header("Authorization", ops).contentType(JSON)
                .content("{\"chargeCode\":\"PENAL_CHARGE\",\"reason\":\"Trying a system charge\"}"))
                .andExpect(jsonPath("$.code").value("CHG-101"));
        mvc.perform(post(base + "/charge-requests").header("Authorization", ops).contentType(JSON)
                .content("{\"chargeCode\":\"VALUATION_CHARGE\",\"reason\":\"Not set up for personal loans\"}"))
                .andExpect(jsonPath("$.code").value("CHG-102"));
        long req = j.body(mvc.perform(post(base + "/charge-requests").header("Authorization", ops).contentType(JSON)
                .content("{\"chargeCode\":\"DOCUMENT_COPY_CHARGE\",\"reason\":\"Copy of agreement asked at branch\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.status").value("REQUESTED"))
                .andExpect(jsonPath("$.data.amount").value(500.00)).andExpect(jsonPath("$.data.gst").value(90.00)))
                .at("/data/id").asLong();
        mvc.perform(post(base + "/charge-requests").header("Authorization", ops).contentType(JSON)
                .content("{\"chargeCode\":\"DOCUMENT_COPY_CHARGE\",\"reason\":\"Second request same charge\"}"))
                .andExpect(jsonPath("$.code").value("CHG-104"));
        mvc.perform(post(base + "/charge-requests/" + req + "/decision").header("Authorization", ops).contentType(JSON)
                .content("{\"action\":\"APPROVE\"}")).andExpect(status().isForbidden());
        mvc.perform(post(base + "/charge-requests/" + req + "/decision").header("Authorization", accounts).contentType(JSON)
                .content("{\"action\":\"APPROVE\",\"remarks\":\"Copy handed over\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("APPROVED"));
        assertThat(find(charges(j, base, ops), "charge_code", "DOCUMENT_COPY_CHARGE").get("outstanding").decimalValue())
                .isEqualByComparingTo("590");
        long swap = j.body(mvc.perform(post(base + "/charge-requests").header("Authorization", ops).contentType(JSON)
                .content("{\"chargeCode\":\"MANDATE_SWAP_CHARGE\",\"reason\":\"Customer changed salary account\"}"))
                .andExpect(status().isCreated())).at("/data/id").asLong();
        mvc.perform(post(base + "/charge-requests/" + swap + "/decision").header("Authorization", accounts).contentType(JSON)
                .content("{\"action\":\"REJECT\",\"remarks\":\"Waived as a goodwill gesture\"}"))
                .andExpect(jsonPath("$.data.status").value("REJECTED"));
        assertThat(charges(j, base, ops).findValuesAsText("charge_code")).doesNotContain("MANDATE_SWAP_CHARGE");
        assertThat(j.body(mvc.perform(get(base + "/charge-requests").header("Authorization", ops))).at("/data").size()).isEqualTo(2);

        // document copies: SOA 2 free a year, the 3rd is charged; NOC only for a closed loan
        for (int i = 1; i <= 2; i++) {
            mvc.perform(post(base + "/document-issues").header("Authorization", ops).contentType(JSON)
                    .content("{\"documentType\":\"SOA\"}")).andExpect(status().isCreated())
                    .andExpect(jsonPath("$.data.copy_no").value(i)).andExpect(jsonPath("$.data.free").value(true));
        }
        JsonNode third = j.body(mvc.perform(post(base + "/document-issues").header("Authorization", ops).contentType(JSON)
                .content("{\"documentType\":\"SOA\",\"remarks\":\"Third copy for the tax office\"}")).andExpect(status().isCreated()));
        assertThat(third.at("/data/free").asBoolean()).isFalse();
        assertThat(third.at("/data/fee_amount").decimalValue()).isEqualByComparingTo("236");
        assertThat(third.at("/data/charge_id").asLong()).isPositive();
        assertThat(third.at("/data/downloadPath").asText()).isEqualTo(base + "/documents/SOA");
        LoanFy fy = new LoanFy(businessDate.today());
        assertThat(third.at("/data/financial_year").asText()).isEqualTo(fy.label);
        mvc.perform(post(base + "/document-issues").header("Authorization", ops).contentType(JSON)
                .content("{\"documentType\":\"INTEREST_CERTIFICATE\"}"))
                .andExpect(jsonPath("$.data.free").value(true))
                .andExpect(jsonPath("$.data.downloadPath").value(base + "/documents/INTEREST_CERTIFICATE?fy=" + fy.endYear));
        mvc.perform(post(base + "/document-issues").header("Authorization", ops).contentType(JSON)
                .content("{\"documentType\":\"NOC\"}")).andExpect(jsonPath("$.code").value("DOC-102"));
        assertThat(j.body(mvc.perform(get(base + "/document-issues").header("Authorization", ops))).at("/data").size()).isEqualTo(4);

        // every posting balanced
        assertThat(jdbc.queryForObject("""
                select count(*) from (select txn_ref from acc_gl_entry group by txn_ref
                having sum(case when dr_cr='DR' then amount else 0 end) <> sum(case when dr_cr='CR' then amount else 0 end)) x""",
                Long.class)).isZero();
        assertThat(j.body(mvc.perform(get(base).header("Authorization", ops))).at("/data/balances/chargesDue").decimalValue())
                .isEqualByComparingTo(new BigDecimal("590").add(new BigDecimal("590")).add(new BigDecimal("236")));
    }

    private JsonNode charges(LosJourney j, String base, String token) throws Exception {
        return j.body(mvc.perform(get(base + "/charges").header("Authorization", token)).andExpect(status().isOk())).at("/data");
    }

    private static JsonNode find(JsonNode list, String field, String value) {
        for (JsonNode n : list) {
            if (value.equals(n.path(field).asText())) {
                return n;
            }
        }
        throw new AssertionError(field + "=" + value + " not in " + list);
    }

    private static final class LoanFy {
        final String label;
        final int endYear;

        LoanFy(java.time.LocalDate d) {
            int start = d.getMonthValue() >= 4 ? d.getYear() : d.getYear() - 1;
            label = start + "-" + String.format("%02d", (start + 1) % 100);
            endYear = start + 1;
        }
    }
}
