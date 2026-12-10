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
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Task 35: a receipt posted with a past value date recomputes DPD history, accrual, late-payment charge and current
 * DPD; a reversal undoes it; re-running changes nothing; unsupported cases are recorded, not applied.
 */
@TestPropertySource(properties = "secureedge.scheduling.enabled=false")
class BackdatedRecomputeIntegrationTest extends PostgresIntegrationTest {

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
    void backdatedReceiptAndItsReversalRecomputeTheHistory() throws Exception {
        var j = new LosJourney(mvc, json);
        String ops = j.login("ops");
        String accounts = j.login("accounts");
        String accounts2 = j.newUser("ACCOUNTS", "PAT001", jdbc.queryForObject("select id from mst_branch where code = 'PAT001'", Long.class));
        long appId = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), LosJourney.pan("4321"));
        j.toCreditAssessment(appId);
        j.completeCredit(appId);
        j.submitUnderwriting(appId, "300000", 36);
        j.sanctionToReady(appId, sms, esign);
        long loanId = j.loanFor(appId);
        mvc.perform(post("/api/v1/lms/loan-accounts/" + loanId + "/disbursals").header("Authorization", ops)
                .header("Idempotency-Key", "BD-" + appId).contentType(JSON).content("{\"mode\":\"NEFT\"}")).andExpect(status().isAccepted());
        drainOutbox(outbox, jdbc);
        String base = "/api/v1/lms/loan-accounts/" + loanId;

        // the first instalment goes unpaid: the late-payment charge is levied the day after it is due, DPD builds up
        int guard = 0;
        while (count("select count(*) from lms_charge where loan_account_id = ? and dedup_key = ?", loanId, "PENAL:" + loanId + ":1") == 0) {
            assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
            assertThat(++guard).isLessThan(90);
        }
        for (int i = 0; i < 4; i++) {
            assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
        }
        LocalDate due1 = jdbc.queryForObject("select due_date from lms_installment_due where loan_account_id = ? and installment_no = 1",
                LocalDate.class, loanId);
        BigDecimal emi = jdbc.queryForObject("select principal_due + interest_due from lms_installment_due where loan_account_id = ? "
                + "and installment_no = 1", BigDecimal.class, loanId);
        LocalDate today = businessDate.today();
        assertThat(loanDpd(loanId)).isPositive();
        int rowsAfterDue = count("select count(*) from lms_dpd_history where loan_account_id = ? and business_date > ? and dpd > 0", loanId, due1);
        assertThat(rowsAfterDue).isGreaterThanOrEqualTo(4);
        BigDecimal accrualBefore = sumAccrual(loanId, due1);

        // the customer actually paid on the due date; the receipt reaches us now
        JsonNode rc = j.body(mvc.perform(post(base + "/receipts").header("Authorization", ops).header("Idempotency-Key", "BDR-" + appId)
                .contentType(JSON).content("{\"amount\":" + emi + ",\"mode\":\"CASH\",\"valueDate\":\"" + due1 + "\"}"))
                .andExpect(status().isCreated()));
        assertThat(rc.at("/data/allocations").toString()).as("the later penal charge is not paid by a backdated receipt").doesNotContain("CHARGE");

        Map<String, Object> run = jdbc.queryForMap("select status, trigger_type, from_date, summary::text s from lms_recompute_run "
                + "where loan_account_id = ? order by id desc limit 1", loanId);
        assertThat(run.get("status")).isEqualTo("DONE");
        assertThat(run.get("trigger_type")).isEqualTo("RECEIPT");
        assertThat(run.get("from_date").toString()).isEqualTo(due1.toString());
        assertThat(count("select count(*) from lms_dpd_history where loan_account_id = ? and business_date >= ? and dpd > 0", loanId, due1))
                .as("DPD history cleared from the value date").isZero();
        assertThat(loanDpd(loanId)).isZero();
        assertThat(jdbc.queryForObject("select status from lms_charge where dedup_key like ?", String.class, "PENAL:" + loanId + ":1#X%"))
                .isEqualTo("WAIVED");
        assertThat(count("select count(*) from lms_charge where loan_account_id = ? and status = 'DUE'", loanId)).isZero();
        assertThat(sumAccrual(loanId, due1)).as("principal fell from the value date, so accrual is lower").isLessThan(accrualBefore);
        assertThat(jdbc.queryForObject("select asset_class from lms_loan_account where id = ?", String.class, loanId)).isIn("STANDARD");

        // running it again by hand changes nothing (idempotent)
        JsonNode again = j.body(mvc.perform(post(base + "/recompute").header("Authorization", accounts).contentType(JSON)
                .content("{\"fromDate\":\"" + due1 + "\",\"reason\":\"Re-run to confirm nothing moves\"}")).andExpect(status().isOk()));
        assertThat(again.at("/data/status").asText()).isEqualTo("DONE");
        assertThat(again.at("/data/summary/dpdRowsChanged").asInt()).isZero();
        assertThat(again.at("/data/summary/accrualRowsChanged").asInt()).isZero();
        assertThat(again.at("/data/summary/penalCancelled").size()).isZero();

        // views and guards
        assertThat(j.body(mvc.perform(get(base + "/recompute").header("Authorization", accounts)).andExpect(status().isOk()))
                .at("/data").size()).isEqualTo(2);
        mvc.perform(post(base + "/recompute").header("Authorization", j.login("maker")).contentType(JSON)
                .content("{\"fromDate\":\"" + due1 + "\",\"reason\":\"not allowed\"}")).andExpect(status().isForbidden());
        mvc.perform(post(base + "/recompute").header("Authorization", accounts).contentType(JSON)
                .content("{\"fromDate\":\"" + today + "\",\"reason\":\"not backdated\"}")).andExpect(jsonPath("$.code").value("RCM-101"));
        JsonNode old = j.body(mvc.perform(post(base + "/recompute").header("Authorization", accounts).contentType(JSON)
                .content("{\"fromDate\":\"" + today.minusDays(400) + "\",\"reason\":\"too old to recompute\"}")).andExpect(status().isOk()));
        assertThat(old.at("/data/status").asText()).isEqualTo("UNSUPPORTED");

        // reversing that receipt undoes it: DPD is back, and the next EOD levies the late-payment charge again
        long rid = j.body(mvc.perform(get(base + "/receipts").header("Authorization", ops))).at("/data/0/id").asLong();
        mvc.perform(post(base + "/receipts/" + rid + "/reversal-request").header("Authorization", accounts).contentType(JSON)
                .content("{\"reason\":\"Cheque dishonoured after posting\"}")).andExpect(status().isOk());
        mvc.perform(post(base + "/receipts/" + rid + "/reversal-approve").header("Authorization", accounts2)).andExpect(status().isOk());
        assertThat(count("select count(*) from lms_recompute_run where loan_account_id = ? and trigger_type = 'RECEIPT_REVERSAL' and status = 'DONE'",
                loanId)).isEqualTo(1);
        assertThat(loanDpd(loanId)).isEqualTo((int) java.time.temporal.ChronoUnit.DAYS.between(due1, today));
        assertThat(count("select count(*) from lms_dpd_history where loan_account_id = ? and business_date > ? and dpd > 0", loanId, due1))
                .as("DPD history restored").isGreaterThanOrEqualTo(rowsAfterDue);
        assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
        assertThat(count("select count(*) from lms_charge where loan_account_id = ? and dedup_key = ? and status = 'DUE'", loanId,
                "PENAL:" + loanId + ":1")).as("penal charge levied afresh").isEqualTo(1);
    }

    private int loanDpd(long loanId) {
        return jdbc.queryForObject("select dpd from lms_loan_account where id = ?", Integer.class, loanId);
    }

    private BigDecimal sumAccrual(long loanId, LocalDate after) {
        return jdbc.queryForObject("select coalesce(sum(amount), 0) from lms_interest_accrual where loan_account_id = ? and accrual_date > ?",
                BigDecimal.class, loanId, after);
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }
}
