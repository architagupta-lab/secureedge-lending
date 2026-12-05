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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Receipt guard rules and reversal edge cases: undisbursed loan, future value date, another branch, reversal
 * guards, reversal of a receipt that paid a charge, reversal on an NPA loan (recognised interest back to
 * suspense), unknown NACH presentation.
 */
@TestPropertySource(properties = "secureedge.scheduling.enabled=false")
class ReceiptRulesIntegrationTest extends PostgresIntegrationTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockSmsAdapter sms;
    @Autowired MockEsignAdapter esign;
    @Autowired OutboxApi outbox;
    @Autowired EodApi eod;
    @Autowired BusinessDateService businessDate;

    private LosJourney j;
    private String ops;
    private int seq;

    @Test
    void receiptRulesAndReversals() throws Exception {
        j = new LosJourney(mvc, json);
        ops = j.login("ops");
        String accounts = j.login("accounts");
        String accounts2 = j.newUser("ACCOUNTS", "PAT001", branch("PAT001"));
        String delhiOps = j.newUser("OPERATIONS", "DEL001", branch("DEL001"));

        long appId = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), LosJourney.pan("4321"));
        j.toCreditAssessment(appId);
        j.completeCredit(appId);
        j.submitUnderwriting(appId, "300000", 36);
        j.sanctionToReady(appId, sms, esign);
        long loanId = j.loanFor(appId);
        String base = "/api/v1/lms/loan-accounts/" + loanId;

        // not yet disbursed -> RCP-101
        receipt(base, ops, "{\"amount\":1000,\"mode\":\"CASH\"}").andExpect(jsonPath("$.code").value("RCP-101"));
        mvc.perform(post(base + "/disbursals").header("Authorization", ops).header("Idempotency-Key", "RR-" + appId)
                .contentType(JSON).content("{\"mode\":\"NEFT\"}")).andExpect(status().isAccepted());
        drainOutbox(outbox, jdbc);
        // value date after the business date -> RCP-102; another branch's user -> 404 (loan hidden)
        receipt(base, ops, "{\"amount\":1000,\"mode\":\"CASH\",\"valueDate\":\"" + businessDate.today().plusDays(1) + "\"}")
                .andExpect(jsonPath("$.code").value("RCP-102"));
        receipt(base, delhiOps, "{\"amount\":1000,\"mode\":\"CASH\"}").andExpect(status().isNotFound());

        // overdue: penal charge levied; a receipt pays it first
        while (loan(base).at("/data/balances/chargesDue").decimalValue().signum() == 0) {
            runEod();
        }
        BigDecimal charges = loan(base).at("/data/balances/chargesDue").decimalValue();
        receipt(base, ops, "{\"amount\":" + charges.add(new BigDecimal("500")) + ",\"mode\":\"CASH\"}").andExpect(status().isCreated());
        long rid = j.body(mvc.perform(get(base + "/receipts").header("Authorization", ops))).at("/data/0/id").asLong();
        assertThat(loan(base).at("/data/balances/chargesDue").decimalValue()).isEqualByComparingTo("0");

        // reversal guards
        mvc.perform(post(base + "/receipts/" + rid + "/reversal-approve").header("Authorization", accounts2))
                .andExpect(jsonPath("$.code").value("RCP-106"));
        reversalRequest(base, rid, accounts).andExpect(status().isOk());
        reversalRequest(base, rid, accounts).andExpect(jsonPath("$.code").value("RCP-105"));
        mvc.perform(post(base + "/receipts/" + rid + "/reversal-approve").header("Authorization", accounts2)).andExpect(status().isOk());
        assertThat(loan(base).at("/data/balances/chargesDue").decimalValue()).as("charge due again after reversal")
                .isEqualByComparingTo(charges);
        assertThat(jdbc.queryForObject("select sum(paid) from lms_charge where loan_account_id = ?", BigDecimal.class, loanId))
                .isEqualByComparingTo("0");
        jdbc.update("delete from lms_receipt_reversal where receipt_id = ?", rid); // allow a new request on a REVERSED receipt
        reversalRequest(base, rid, accounts).andExpect(jsonPath("$.code").value("RCP-104"));

        // NPA: interest collected is recognised from suspense; reversing that receipt sends it back to suspense
        while (!"NPA".equals(loan(base).at("/data/loan/status").asText())) {
            runEod();
        }
        JsonNode l = loan(base);
        BigDecimal pay = l.at("/data/balances/chargesDue").decimalValue().add(new BigDecimal("2000"));
        receipt(base, ops, "{\"amount\":" + pay + ",\"mode\":\"CASH\"}").andExpect(status().isCreated());
        JsonNode rcpt = j.body(mvc.perform(get(base + "/receipts").header("Authorization", ops))).at("/data/0");
        long npaRid = rcpt.get("id").asLong();
        String receiptNo = rcpt.get("receipt_no").asText();
        BigDecimal recognised = jdbc.queryForObject("select coalesce(sum(amount), 0) from acc_gl_entry where txn_ref = ? and dr_cr = 'CR'",
                BigDecimal.class, "NPAINC-" + receiptNo);
        assertThat(recognised).isPositive();
        reversalRequest(base, npaRid, accounts).andExpect(status().isOk());
        mvc.perform(post(base + "/receipts/" + npaRid + "/reversal-approve").header("Authorization", accounts2)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("""
                select coalesce(sum(amount), 0) from acc_gl_entry where txn_ref = ? and logical_account = 'INTEREST_SUSPENSE' and dr_cr = 'CR'""",
                BigDecimal.class, "REV-NPAINC-" + receiptNo)).isEqualByComparingTo(recognised);

        // NACH response for an unknown presentation
        mvc.perform(post("/api/v1/lms/nach/responses").header("Authorization", ops).contentType(JSON)
                .content("{\"items\":[{\"presentationId\":-42,\"status\":\"SUCCESS\",\"utr\":\"X\"}]}"))
                .andExpect(jsonPath("$.code").value("NACH-404"));
        assertThat(j.body(mvc.perform(get("/api/v1/lms/nach/pending").header("Authorization", ops))).at("/data").isArray()).isTrue();
        assertThat(jdbc.queryForObject("""
                select count(*) from (select txn_ref from acc_gl_entry group by txn_ref
                having sum(case when dr_cr='DR' then amount else 0 end) <> sum(case when dr_cr='CR' then amount else 0 end)) x""",
                Long.class)).isZero();
    }

    private org.springframework.test.web.servlet.ResultActions receipt(String base, String token, String body) throws Exception {
        return mvc.perform(post(base + "/receipts").header("Authorization", token).header("Idempotency-Key", "RRR-" + base.hashCode() + "-" + (++seq))
                .contentType(JSON).content(body));
    }

    private org.springframework.test.web.servlet.ResultActions reversalRequest(String base, long rid, String token) throws Exception {
        return mvc.perform(post(base + "/receipts/" + rid + "/reversal-request").header("Authorization", token).contentType(JSON)
                .content("{\"reason\":\"Cheque returned unpaid by drawee bank\"}"));
    }

    private long branch(String code) {
        return jdbc.queryForObject("select id from mst_branch where code = ?", Long.class, code);
    }

    private void runEod() {
        assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
    }

    private JsonNode loan(String base) throws Exception {
        return j.body(mvc.perform(get(base).header("Authorization", ops)));
    }
}
