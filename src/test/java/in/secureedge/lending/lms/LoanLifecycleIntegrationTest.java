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
import in.secureedge.lending.platform.common.finance.DatedScheduleCalculator;
import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.common.money.Rate;
import in.secureedge.lending.platform.integration.api.OutboxApi;
import in.secureedge.lending.platform.integration.client.cbs.MockCbsAdapter;
import in.secureedge.lending.platform.integration.client.esign.MockEsignAdapter;
import in.secureedge.lending.platform.integration.client.sms.MockSmsAdapter;
import in.secureedge.lending.support.LosJourney;
import in.secureedge.lending.support.LosJourney.NewApp;
import in.secureedge.lending.support.PostgresIntegrationTest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * One loan through Phase 4: handoff -> disbursal (CBS timeout + outbox retry, idempotency) -> ledger + GL ->
 * schedule -> EOD days -> EMI demand -> DPD -> receipts (appropriation, duplicates) -> DPD back to 0.
 */
@TestPropertySource(properties = "secureedge.scheduling.enabled=false") // drive the outbox deterministically
class LoanLifecycleIntegrationTest extends PostgresIntegrationTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockSmsAdapter sms;
    @Autowired MockEsignAdapter esign;
    @Autowired MockCbsAdapter cbs;
    @Autowired OutboxApi outbox;
    @Autowired EodApi eod;
    @Autowired BusinessDateService businessDate;

    @Test
    void loanLifecycle() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        long appId = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), LosJourney.pan("4321"));
        toReadyForDisbursal(j, appId);
        String ops = j.login("ops");

        // loan account created from the handoff event (async listener)
        JsonNode loans = null;
        for (int i = 0; i < 80; i++) {
            loans = j.body(mvc.perform(get("/api/v1/lms/loan-accounts?applicationId=" + appId).header("Authorization", ops)));
            if (loans.at("/data/content").size() == 1) {
                break;
            }
            Thread.sleep(100);
        }
        long loanId = loans.at("/data/content/0/id").asLong();
        assertThat(loans.at("/data/content/0/loanNo").asText()).matches("LN/PAT001/\\d{4}/\\d{6}");
        assertThat(loans.at("/data/content/0/status").asText()).isEqualTo("CREATED");
        String base = "/api/v1/lms/loan-accounts/" + loanId;

        // disbursal: Idempotency-Key required; CBS times out once -> outbox retries
        mvc.perform(post(base + "/disbursals").header("Authorization", ops).contentType(JSON).content("{\"mode\":\"NEFT\"}"))
                .andExpect(jsonPath("$.code").value("DSB-100"));
        String key = "DSB-" + appId + "-1";
        mvc.perform(post(base + "/disbursals").header("Authorization", ops).header("Idempotency-Key", key)
                .contentType(JSON).content("{\"mode\":\"NEFT\"}")).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.netAmount").value(294690.00));
        cbs.failNext(1);
        outbox.dispatchDue();
        assertThat(jdbc.queryForObject("select attempts from int_outbox where event_type='CBS_DISBURSE' order by id desc limit 1",
                Integer.class)).isEqualTo(1);
        jdbc.update("update int_outbox set next_attempt_at = now() where status = 'PENDING'"); // skip the backoff wait
        drainOutbox(outbox, jdbc);
        // replaying the same request returns the same disbursal - no second payout
        mvc.perform(post(base + "/disbursals").header("Authorization", ops).header("Idempotency-Key", key)
                .contentType(JSON).content("{\"mode\":\"NEFT\"}")).andExpect(jsonPath("$.data.status").value("SUCCESS"));
        assertThat(jdbc.queryForObject("select count(*) from lms_disbursal where loan_account_id = ?", Long.class, loanId)).isEqualTo(1L);

        JsonNode loan = j.body(mvc.perform(get(base).header("Authorization", ops)));
        assertThat(loan.at("/data/loan/status").asText()).isEqualTo("ACTIVE");
        assertThat(loan.at("/data/balances/principalOutstanding").decimalValue()).isEqualByComparingTo("300000.00");
        assertThat(loan.at("/data/balances/chargesDue").decimalValue()).isEqualByComparingTo("0");
        assertThat(loan.at("/data/disbursals/0/utr").asText()).startsWith("CBS");
        mvc.perform(get("/api/v1/los/applications/" + appId).header("Authorization", j.maker))
                .andExpect(jsonPath("$.data.status").value("DISBURSED"));
        assertThat(sms.lastMessage("9812340007")).contains("disbursed").contains("294690.00");

        // schedule = golden-tested calculator for the actual disbursal date
        LocalDate disbursedOn = LocalDate.parse(loan.at("/data/disbursals/0/value_date").asText());
        var expected = DatedScheduleCalculator.build(Money.of("300000"), Rate.of("11.5"), 36, Money.of("9893"), disbursedOn, 5);
        JsonNode sched = j.body(mvc.perform(get(base + "/schedule").header("Authorization", ops)));
        assertThat(sched.at("/data").size()).isEqualTo(36);
        assertThat(sched.at("/data/0/due_date").asText()).isEqualTo(expected.firstDueDate().toString());
        assertThat(sched.at("/data/0/emi").decimalValue()).isEqualByComparingTo(expected.rows().get(0).emi().amount());
        assertThat(sched.at("/data/35/closing_principal").decimalValue()).isEqualByComparingTo("0");

        // EOD every day up to and including the first due date
        LocalDate firstDue = expected.firstDueDate();
        int days = 0;
        while (!businessDate.today().isAfter(firstDue)) {
            assertThat(eod.run("test").status()).isEqualTo("COMPLETED");
            days++;
        }
        assertThat(days).isBetween(1, 70);
        BigDecimal firstAccrual = jdbc.queryForObject("""
                select amount from lms_interest_accrual where loan_account_id = ? order by accrual_date limit 1""",
                BigDecimal.class, loanId);
        assertThat(firstAccrual).isEqualByComparingTo("94.52"); // 300000 x 11.5% / 365
        loan = j.body(mvc.perform(get(base).header("Authorization", ops)));
        assertThat(loan.at("/data/openDues").size()).isEqualTo(1);
        assertThat(loan.at("/data/loan/dpd").asInt()).isZero(); // due date itself = DPD 0

        assertThat(eod.run("test").status()).isEqualTo("COMPLETED"); // day after due
        loan = j.body(mvc.perform(get(base).header("Authorization", ops)));
        assertThat(loan.at("/data/loan/dpd").asInt()).isEqualTo(1);
        assertThat(loan.at("/data/loan/status").asText()).isEqualTo("OVERDUE");

        // partial receipt: overdue interest first, then principal
        BigDecimal int1 = expected.rows().get(0).interest().amount();
        // the day after the due date a late-payment charge (PL: flat 300) was levied -> appropriated first
        BigDecimal penal = new BigDecimal("300");
        // charge + interest + 1000 of principal; sized from the schedule because the first interest depends on the
        // disbursal date (a fixed 5000 did not cover the interest of a long broken first period, e.g. disbursal on the 7th)
        BigDecimal part = penal.add(int1).add(new BigDecimal("1000"));
        JsonNode r1 = j.body(mvc.perform(post(base + "/receipts").header("Authorization", ops).header("Idempotency-Key", "R-" + appId + "-1")
                .contentType(JSON).content("{\"amount\":" + part + ",\"mode\":\"UPI\",\"externalRef\":\"UPI-" + appId + "-A\"}"))
                .andExpect(status().isCreated()));
        assertThat(r1.at("/data/allocations/0/component").asText()).isEqualTo("CHARGE");
        assertThat(r1.at("/data/allocations/0/amount").decimalValue()).isEqualByComparingTo(penal);
        assertThat(r1.at("/data/allocations/1/component").asText()).isEqualTo("INTEREST");
        assertThat(r1.at("/data/allocations/1/amount").decimalValue()).isEqualByComparingTo(int1);
        assertThat(r1.at("/data/allocations/2/amount").decimalValue())
                .isEqualByComparingTo(part.subtract(penal).subtract(int1));
        mvc.perform(post(base + "/receipts").header("Authorization", ops).header("Idempotency-Key", "R-" + appId + "-dup")
                .contentType(JSON).content("{\"amount\":" + part + ",\"mode\":\"UPI\",\"externalRef\":\"UPI-" + appId + "-A\"}"))
                .andExpect(jsonPath("$.code").value("RCP-103"));
        mvc.perform(post(base + "/receipts").header("Authorization", ops).header("Idempotency-Key", "R-" + appId + "-1")
                .contentType(JSON).content("{\"amount\":" + part + ",\"mode\":\"UPI\",\"externalRef\":\"UPI-" + appId + "-A\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.replay").value(true));

        assertThat(eod.run("test").status()).isEqualTo("COMPLETED");
        loan = j.body(mvc.perform(get(base).header("Authorization", ops)));
        assertThat(loan.at("/data/loan/dpd").asInt()).as("still overdue above tolerance").isEqualTo(2);

        // pay the rest (EMI + penal - first part) + 100 extra -> instalment cleared, 100 parked as excess
        BigDecimal rest = expected.rows().get(0).emi().amount().add(penal).subtract(part);
        JsonNode r2 = j.body(mvc.perform(post(base + "/receipts").header("Authorization", ops).header("Idempotency-Key", "R-" + appId + "-2")
                .contentType(JSON).content("{\"amount\":" + rest.add(new BigDecimal("100")) + ",\"mode\":\"CASH\"}"))
                .andExpect(status().isCreated()));
        assertThat(r2.at("/data/allocations/1/component").asText()).isEqualTo("EXCESS");
        assertThat(r2.at("/data/allocations/1/amount").decimalValue()).isEqualByComparingTo("100");
        assertThat(eod.run("test").status()).isEqualTo("COMPLETED");
        loan = j.body(mvc.perform(get(base).header("Authorization", ops)));
        assertThat(loan.at("/data/loan/dpd").asInt()).isZero();
        assertThat(loan.at("/data/loan/status").asText()).isEqualTo("ACTIVE");
        assertThat(loan.at("/data/balances/excess").decimalValue()).isEqualByComparingTo("100");
        assertThat(loan.at("/data/balances/principalOutstanding").decimalValue())
                .isEqualByComparingTo(new BigDecimal("300000").subtract(expected.rows().get(0).principal().amount()));

        // every journal in the GL balances, and the ledger re-derives the same principal
        assertThat(jdbc.queryForObject("""
                select count(*) from (select txn_ref from acc_gl_entry group by txn_ref
                having sum(case when dr_cr='DR' then amount else 0 end) <> sum(case when dr_cr='CR' then amount else 0 end)) x""",
                Long.class)).isZero();
        // THIS disbursal was paid out exactly once despite the retry (other tests share the database)
        long disbursalId = jdbc.queryForObject("select id from lms_disbursal where loan_account_id = ?", Long.class, loanId);
        assertThat(jdbc.queryForObject("""
                select count(*) from int_api_log where system='CBS_MOCK' and endpoint='disburse' and outcome='OK' and reference_id = ?""",
                Long.class, "DSB-" + disbursalId)).isEqualTo(1L);
    }

    /** LOS stages 5-8 for a clean profile (API, as in DocumentationToDisbursalReadyIntegrationTest). */
    private void toReadyForDisbursal(LosJourney j, long id) throws Exception {
        j.toCreditAssessment(id);
        j.completeCredit(id);
        j.submitUnderwriting(id, "300000", 36);
        String base = "/api/v1/los/applications/" + id;
        mvc.perform(post(base + "/decision").header("Authorization", j.login("bm")).contentType(JSON)
                .content("{\"action\":\"APPROVE\",\"amount\":300000,\"roi\":11.5,\"tenure\":36}"))
                .andExpect(jsonPath("$.data.result").value("SANCTIONED"));
        for (int i = 0; i < 80; i++) {
            if (j.body(mvc.perform(get(base + "/kfs").header("Authorization", j.maker))).at("/data/kfs/id").isNumber()) {
                break;
            }
            Thread.sleep(150);
        }
        mvc.perform(post(base + "/kfs/shown").header("Authorization", j.maker));
        mvc.perform(post(base + "/kfs/otp").header("Authorization", j.maker));
        Matcher m = Pattern.compile("is (\\d{6})").matcher(sms.lastMessage("9812340007"));
        assertThat(m.find()).isTrue();
        mvc.perform(post(base + "/kfs/accept").header("Authorization", j.maker).contentType(JSON)
                .content("{\"otp\":\"" + m.group(1) + "\"}")).andExpect(status().isOk());
        String txn = j.body(mvc.perform(post(base + "/esign/initiate").header("Authorization", j.maker))).at("/data/transactionId").asText();
        String body = "{\"transactionId\":\"" + txn + "\",\"status\":\"SUCCESS\",\"signedPdfBase64\":\""
                + Base64.getEncoder().encodeToString("%PDF-1.4\n%%EOF".getBytes()) + "\"}";
        mvc.perform(post("/api/v1/los/esign/callback").contentType(JSON).content(body).header("X-Signature", esign.sign(body)));
        mvc.perform(post(base + "/mandate").header("Authorization", j.maker).contentType(JSON).content("{\"type\":\"ENACH\"}"));
        mvc.perform(post(base + "/ready-for-disbursal").header("Authorization", j.login("ops"))).andExpect(status().isOk());
    }
}
