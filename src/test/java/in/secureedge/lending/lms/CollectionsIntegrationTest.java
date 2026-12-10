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

/** Phase 4 collections: NACH present / bounce / re-present / success, penal + bounce charges, reversal, GL posting. */
@TestPropertySource(properties = "secureedge.scheduling.enabled=false")
class CollectionsIntegrationTest extends PostgresIntegrationTest {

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
    void nachChargesReversalAndGlPosting() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        long appId = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), LosJourney.pan("4321"));
        j.toCreditAssessment(appId);
        j.completeCredit(appId);
        j.submitUnderwriting(appId, "300000", 36);
        j.sanctionToReady(appId, sms, esign);
        long loanId = j.loanFor(appId);
        String ops = j.login("ops");
        String accounts = j.login("accounts");
        String base = "/api/v1/lms/loan-accounts/" + loanId;
        mvc.perform(post(base + "/disbursals").header("Authorization", ops).header("Idempotency-Key", "C-" + appId)
                .contentType(JSON).content("{\"mode\":\"NEFT\"}")).andExpect(status().isAccepted());
        drainOutbox(outbox, jdbc);
        LocalDate firstDue = LocalDate.parse(j.body(mvc.perform(get(base).header("Authorization", ops))).at("/data/loan/firstEmiDate").asText());

        // EOD through the due date: demand raised and NACH presented (attempt 1)
        while (!businessDate.today().isAfter(firstDue)) {
            assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
        }
        JsonNode nach = j.body(mvc.perform(get(base + "/nach").header("Authorization", ops)));
        assertThat(nach.at("/data").size()).isEqualTo(1);
        long p1 = nach.at("/data/0/id").asLong();
        BigDecimal emi1 = nach.at("/data/0/amount").decimalValue();
        assertThat(nach.at("/data/0/presentation_date").asText()).isEqualTo(firstDue.toString());

        // day after due: late-payment charge once; then the bank returns the debit
        assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
        assertThat(eod.run("t").status()).as("re-run next day: still one penal charge").isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("select count(*) from lms_charge where loan_account_id = ? and charge_code = 'PENAL_CHARGE'",
                Long.class, loanId)).isEqualTo(1L);
        String bounce = "{\"items\":[{\"presentationId\":" + p1 + ",\"status\":\"BOUNCED\",\"reasonCode\":\"01\"}]}";
        mvc.perform(post("/api/v1/lms/nach/responses").header("Authorization", ops).contentType(JSON).content(bounce))
                .andExpect(jsonPath("$.data.processed").value(1));
        mvc.perform(post("/api/v1/lms/nach/responses").header("Authorization", ops).contentType(JSON).content(bounce))
                .andExpect(jsonPath("$.data.processed").value(0)); // duplicate response line ignored
        assertThat(jdbc.queryForObject("select amount from lms_charge where loan_account_id = ? and charge_code = 'BOUNCE_CHARGE'",
                BigDecimal.class, loanId)).isEqualByComparingTo("500");
        // bounce journey (Blueprint 16.4): the SMS is queued at once and sent unless today's per-customer cap is used up -
        // simulated business days pass in seconds here, so the earlier reminders of this run count against today's cap
        var bounced = jdbc.queryForMap("""
                select status, status_reason, content_masked from com_message where loan_account_id = ? and template_code = 'NACH_BOUNCED'""",
                loanId);
        java.time.LocalTime nowIst = java.time.LocalTime.now(java.time.ZoneId.of("Asia/Kolkata"));
        if ("SENT".equals(bounced.get("status"))) {
            assertThat((String) bounced.get("content_masked")).contains("could not be collected").contains("Grievance");
        } else if ("QUEUED".equals(bounced.get("status"))) {
            // run outside the 08:00-19:00 recovery window: it waits for the next window
            assertThat(nowIst.isBefore(java.time.LocalTime.of(8, 0)) || !nowIst.isBefore(java.time.LocalTime.of(19, 0))).isTrue();
        } else {
            assertThat(bounced.get("status_reason")).isEqualTo("FREQUENCY_CAP");
        }
        JsonNode loan = j.body(mvc.perform(get(base).header("Authorization", ops)));
        assertThat(loan.at("/data/balances/chargesDue").decimalValue()).isEqualByComparingTo("800"); // 300 penal + 500 bounce

        // re-presented 3 days after the first presentation (attempt 2), then succeeds
        while (j.body(mvc.perform(get(base + "/nach").header("Authorization", ops))).at("/data").size() < 2) {
            assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
        }
        nach = j.body(mvc.perform(get(base + "/nach").header("Authorization", ops)));
        assertThat(nach.at("/data/0/attempt").asInt()).isEqualTo(2);
        assertThat(nach.at("/data/0/presentation_date").asText()).isEqualTo(firstDue.plusDays(3).toString());
        long p2 = nach.at("/data/0/id").asLong();
        mvc.perform(post("/api/v1/lms/nach/responses").header("Authorization", ops).contentType(JSON)
                .content("{\"items\":[{\"presentationId\":" + p2 + ",\"status\":\"SUCCESS\",\"utr\":\"NACHUTR" + appId + "\"}]}"))
                .andExpect(jsonPath("$.data.processed").value(1));
        JsonNode receipts = j.body(mvc.perform(get(base + "/receipts").header("Authorization", ops)));
        assertThat(receipts.at("/data/0/mode").asText()).isEqualTo("NACH");
        assertThat(receipts.at("/data/0/amount").decimalValue()).isEqualByComparingTo(emi1);
        loan = j.body(mvc.perform(get(base).header("Authorization", ops)));
        assertThat(loan.at("/data/balances/chargesDue").decimalValue()).as("charges appropriated first").isEqualByComparingTo("0");
        assertThat(loan.at("/data/balances/principalDue").decimalValue()).as("800 of EMI principal still due")
                .isEqualByComparingTo("800");

        // branch receipt clears it; reversal needs a different checker
        JsonNode cash = j.body(mvc.perform(post(base + "/receipts").header("Authorization", ops).header("Idempotency-Key", "CASH-" + appId)
                .contentType(JSON).content("{\"amount\":800,\"mode\":\"CASH\"}")).andExpect(status().isCreated()));
        long cashId = j.body(mvc.perform(get(base + "/receipts").header("Authorization", ops))).at("/data/0/id").asLong();
        assertThat(cash.at("/data/allocations/0/component").asText()).isEqualTo("PRINCIPAL");
        mvc.perform(post(base + "/receipts/" + cashId + "/reversal-request").header("Authorization", accounts).contentType(JSON)
                .content("{\"reason\":\"Counterfeit note found in cash deposit\"}")).andExpect(status().isOk());
        mvc.perform(post(base + "/receipts/" + cashId + "/reversal-approve").header("Authorization", accounts))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("RCP-107"));
        // a second accounts user approves
        String admin = j.login("admin");
        String uname = "acct2" + System.nanoTime() % 100000;
        mvc.perform(post("/api/v1/admin/users").header("Authorization", admin).contentType(JSON).content("""
                {"username":"%s","fullName":"Second Accountant","branchId":%d,"roles":["ACCOUNTS"],"temporaryPassword":"Temp#Pass2026"}"""
                .formatted(uname, jdbc.queryForObject("select id from mst_branch where code='PAT001'", Long.class))))
                .andExpect(status().isCreated());
        String tmp = j.body(mvc.perform(post("/api/v1/auth/login").contentType(JSON)
                .content("{\"username\":\"" + uname + "\",\"password\":\"Temp#Pass2026\"}"))).at("/data/accessToken").asText();
        String acct2 = "Bearer " + j.body(mvc.perform(post("/api/v1/auth/change-password").header("Authorization", "Bearer " + tmp)
                .contentType(JSON).content("{\"currentPassword\":\"Temp#Pass2026\",\"newPassword\":\"Acct#Second2026\"}")))
                .at("/data/accessToken").asText();
        mvc.perform(post(base + "/receipts/" + cashId + "/reversal-approve").header("Authorization", acct2)).andExpect(status().isOk());
        loan = j.body(mvc.perform(get(base).header("Authorization", ops)));
        assertThat(loan.at("/data/balances/principalDue").decimalValue()).isEqualByComparingTo("800");
        assertThat(jdbc.queryForObject("select count(*) from lms_ledger_entry where loan_account_id = ? and txn_type = 'REVERSAL'",
                Long.class, loanId)).isEqualTo(1L);
        assertThat(j.body(mvc.perform(get(base + "/receipts").header("Authorization", ops))).at("/data/0/status").asText())
                .isEqualTo("REVERSED");

        // GL: everything up to yesterday was sent to CBS; all journals balance
        assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("select count(*) from acc_gl_entry where not posted_to_cbs and value_date < ?",
                Long.class, businessDate.today())).isZero();
        assertThat(jdbc.queryForObject("""
                select count(*) from (select txn_ref from acc_gl_entry group by txn_ref
                having sum(case when dr_cr='DR' then amount else 0 end) <> sum(case when dr_cr='CR' then amount else 0 end)) x""",
                Long.class)).isZero();
    }
}
