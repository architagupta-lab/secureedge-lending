package in.secureedge.lending.lms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.batch.api.EodApi;
import in.secureedge.lending.platform.integration.api.OutboxApi;
import in.secureedge.lending.platform.integration.client.esign.MockEsignAdapter;
import in.secureedge.lending.platform.integration.client.sms.MockSmsAdapter;
import in.secureedge.lending.support.LosJourney;
import in.secureedge.lending.support.LosJourney.NewApp;
import in.secureedge.lending.support.PostgresIntegrationTest;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** Task 30 - charge waiver: request (maker) -> approve / reject (checker) -> charge, ledger and GL. */
@TestPropertySource(properties = "secureedge.scheduling.enabled=false")
class ChargeWaiverIntegrationTest extends PostgresIntegrationTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockSmsAdapter sms;
    @Autowired MockEsignAdapter esign;
    @Autowired OutboxApi outbox;
    @Autowired EodApi eod;
    @Autowired BusinessDateService businessDate;

    @Test
    void penalChargeWaivedInPartThenRejected() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        String ops = j.login("ops");
        String accounts = j.login("accounts");
        long appId = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), LosJourney.pan("4321"));
        j.toCreditAssessment(appId);
        j.completeCredit(appId);
        j.submitUnderwriting(appId, "300000", 36);
        j.sanctionToReady(appId, sms, esign);
        long loanId = j.loanFor(appId);
        String base = "/api/v1/lms/loan-accounts/" + loanId;
        mvc.perform(post(base + "/disbursals").header("Authorization", ops).header("Idempotency-Key", "WV-" + appId)
                .contentType(JSON).content("{\"mode\":\"NEFT\"}")).andExpect(status().isAccepted());
        drainOutbox(outbox, jdbc);

        // first EMI left unpaid -> PENAL_CHARGE (Rs 300 flat, no GST) on the first overdue day
        LocalDate firstDue = LocalDate.parse(j.body(mvc.perform(get(base).header("Authorization", ops)))
                .at("/data/loan/firstEmiDate").asText());
        while (!businessDate.today().isAfter(firstDue.plusDays(1))) {
            assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
        }
        JsonNode charges = j.body(mvc.perform(get(base + "/charges").header("Authorization", ops)).andExpect(status().isOk()));
        JsonNode penal = null;
        for (JsonNode c : charges.at("/data")) {
            if ("PENAL_CHARGE".equals(c.get("charge_code").asText())) {
                penal = c;
            }
        }
        assertThat(penal).isNotNull();
        long chargeId = penal.get("id").asLong();
        assertThat(penal.get("outstanding").decimalValue()).isEqualByComparingTo("300");
        BigDecimal chargesBefore = j.body(mvc.perform(get(base).header("Authorization", ops)))
                .at("/data/balances/chargesDue").decimalValue();

        // validation: more than outstanding, short reason
        mvc.perform(post(base + "/waivers").header("Authorization", ops).contentType(JSON)
                .content("{\"chargeId\":" + chargeId + ",\"amount\":500,\"reason\":\"Customer hospitalised in March\"}"))
                .andExpect(jsonPath("$.code").value("WVR-103"));
        mvc.perform(post(base + "/waivers").header("Authorization", ops).contentType(JSON)
                .content("{\"chargeId\":" + chargeId + ",\"amount\":100,\"reason\":\"short\"}"))
                .andExpect(status().isBadRequest());

        // maker requests 100 of 300
        JsonNode w = j.body(mvc.perform(post(base + "/waivers").header("Authorization", ops).contentType(JSON)
                .content("{\"chargeId\":" + chargeId + ",\"amount\":100,\"reason\":\"Customer hospitalised in March\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.status").value("REQUESTED")));
        long waiverId = w.at("/data/id").asLong();
        mvc.perform(post(base + "/waivers").header("Authorization", ops).contentType(JSON)
                .content("{\"chargeId\":" + chargeId + ",\"amount\":50,\"reason\":\"Second request same charge\"}"))
                .andExpect(jsonPath("$.code").value("WVR-104"));

        // the maker's role cannot decide; ACCOUNTS approves
        mvc.perform(post(base + "/waivers/" + waiverId + "/decision").header("Authorization", ops).contentType(JSON)
                .content("{\"action\":\"APPROVE\"}")).andExpect(status().isForbidden());
        mvc.perform(post(base + "/waivers/" + waiverId + "/decision").header("Authorization", accounts).contentType(JSON)
                .content("{\"action\":\"APPROVE\",\"remarks\":\"Hospital bills verified\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("APPROVED"))
                .andExpect(jsonPath("$.data.value_date").value(businessDate.today().toString()));
        mvc.perform(post(base + "/waivers/" + waiverId + "/decision").header("Authorization", accounts).contentType(JSON)
                .content("{\"action\":\"APPROVE\"}")).andExpect(jsonPath("$.code").value("WVR-404"));

        JsonNode after = j.body(mvc.perform(get(base + "/charges").header("Authorization", ops)));
        JsonNode c = find(after, chargeId);
        assertThat(c.get("waived").decimalValue()).isEqualByComparingTo("100");
        assertThat(c.get("outstanding").decimalValue()).isEqualByComparingTo("200");
        assertThat(c.get("status").asText()).isEqualTo("DUE");
        assertThat(j.body(mvc.perform(get(base).header("Authorization", ops))).at("/data/balances/chargesDue").decimalValue())
                .isEqualByComparingTo(chargesBefore.subtract(new BigDecimal("100")));
        assertThat(jdbc.queryForObject("select count(*) from lms_ledger_entry where loan_account_id = ? and txn_type = 'WAIVER'"
                + " and component = 'CHARGE' and dr_cr = 'CR' and amount = 100", Long.class, loanId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select amount from acc_gl_entry where txn_ref = ? and dr_cr = 'DR'",
                BigDecimal.class, "WVR-" + waiverId)).isEqualByComparingTo("100");

        // whole remaining outstanding requested (no amount) and rejected -> nothing changes
        long second = j.body(mvc.perform(post(base + "/waivers").header("Authorization", ops).contentType(JSON)
                .content("{\"chargeId\":" + chargeId + ",\"reason\":\"Customer asked to waive the rest\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.amount").value(200.00))).at("/data/id").asLong();
        mvc.perform(post(base + "/waivers/" + second + "/decision").header("Authorization", accounts).contentType(JSON)
                .content("{\"action\":\"REJECT\",\"remarks\":\"Not within waiver policy\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("REJECTED"));
        assertThat(find(j.body(mvc.perform(get(base + "/charges").header("Authorization", ops))), chargeId)
                .get("outstanding").decimalValue()).isEqualByComparingTo("200");
        assertThat(j.body(mvc.perform(get(base + "/waivers").header("Authorization", ops))).at("/data").size()).isEqualTo(2);

        assertThat(jdbc.queryForObject("""
                select count(*) from (select txn_ref from acc_gl_entry group by txn_ref
                having sum(case when dr_cr='DR' then amount else 0 end) <> sum(case when dr_cr='CR' then amount else 0 end)) x""",
                Long.class)).isZero();
    }

    private static JsonNode find(JsonNode list, long chargeId) {
        for (JsonNode c : list.at("/data")) {
            if (c.get("id").asLong() == chargeId) {
                return c;
            }
        }
        throw new AssertionError("charge " + chargeId + " not listed");
    }
}
