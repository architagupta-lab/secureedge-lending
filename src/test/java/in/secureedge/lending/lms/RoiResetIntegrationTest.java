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
import in.secureedge.lending.platform.common.finance.EmiCalculator;
import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.common.money.Rate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** Task 30 - benchmark rate maker-checker and floating-rate ROI reset (single loan and bulk run). */
@TestPropertySource(properties = "secureedge.scheduling.enabled=false")
class RoiResetIntegrationTest extends PostgresIntegrationTest {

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

    @Test
    void floatingLoanResetsWithItsBenchmark() throws Exception {
        j = new LosJourney(mvc, json);
        ops = j.login("ops");
        String admin = j.login("admin");
        String accounts = j.login("accounts");
        long appId = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), LosJourney.pan("4321"));
        j.toCreditAssessment(appId);
        j.completeCredit(appId);
        j.submitUnderwriting(appId, "300000", 36);
        j.sanctionToReady(appId, sms, esign);
        long loanId = j.loanFor(appId);
        String base = "/api/v1/lms/loan-accounts/" + loanId;
        mvc.perform(post(base + "/disbursals").header("Authorization", ops).header("Idempotency-Key", "RR-" + appId)
                .contentType(JSON).content("{\"mode\":\"NEFT\"}")).andExpect(status().isAccepted());
        drainOutbox(outbox, jdbc);

        // PL_SALARIED is a fixed-rate product
        mvc.perform(get(base + "/roi-reset/preview").header("Authorization", ops)).andExpect(jsonPath("$.code").value("ROI-101"));
        String bmk = "TR" + appId; // own benchmark per run (the test database is shared)
        jdbc.update("update lms_loan_account set interest_type = 'FLOATING', benchmark = ? where id = ?", bmk, loanId);
        mvc.perform(get(base + "/roi-reset/preview").header("Authorization", ops)).andExpect(jsonPath("$.code").value("ROI-102"));

        // rate history: 6.50 since 2020 (in force at disbursal), 7.00 from tomorrow - each needs a checker
        long r1 = rate(admin, bmk, "6.50", "2020-01-01");
        mvc.perform(post("/api/v1/admin/benchmark-rates/" + r1 + "/decision").header("Authorization", admin).contentType(JSON)
                .content("{\"action\":\"APPROVE\"}")).andExpect(status().isForbidden());
        approve(accounts, r1);
        mvc.perform(post("/api/v1/admin/benchmark-rates").header("Authorization", admin).contentType(JSON)
                .content("{\"benchmark\":\"" + bmk + "\",\"rate\":6.6,\"effectiveFrom\":\"2020-01-01\"}"))
                .andExpect(jsonPath("$.code").value("BMR-102"));
        mvc.perform(get(base + "/roi-reset/preview").header("Authorization", ops))
                .andExpect(jsonPath("$.data.result").value("NO_CHANGE")).andExpect(jsonPath("$.data.newRoi").value(11.5));
        assertThat(eod.run("t").status()).isEqualTo("COMPLETED"); // the new rate starts after the disbursal date
        long r2 = rate(admin, bmk, "7.00", businessDate.today().toString());
        JsonNode pending = j.body(mvc.perform(get(base + "/roi-reset/preview").header("Authorization", ops)));
        assertThat(pending.at("/data/benchmarkRate").decimalValue()).isEqualByComparingTo("6.5"); // 7.00 not approved yet
        approve(accounts, r2);

        // spread 11.50 - 6.50 = 5.00; new ROI 7.00 + 5.00 = 12.00, EMI recomputed on the remaining 36
        JsonNode p = j.body(mvc.perform(get(base + "/roi-reset/preview").header("Authorization", ops)));
        assertThat(p.at("/data/result").asText()).isEqualTo("PREVIEW");
        assertThat(p.at("/data/spread").decimalValue()).isEqualByComparingTo("5.00");
        assertThat(p.at("/data/newRoi").decimalValue()).isEqualByComparingTo("12.00");
        BigDecimal principal = p.at("/data/principal").decimalValue();
        Money emi12 = EmiCalculator.emi(Money.of(principal), Rate.of("12"), 36, EmiCalculator.EmiRounding.NEAREST_RUPEE);
        assertThat(p.at("/data/newEmi").decimalValue()).isEqualByComparingTo(emi12.amount());

        mvc.perform(post(base + "/roi-reset").header("Authorization", ops).contentType(JSON).content("{\"option\":\"CHANGE_EMI\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.result").value("RESET"));
        JsonNode l = j.body(mvc.perform(get(base).header("Authorization", ops)));
        assertThat(l.at("/data/loan/roi").decimalValue()).isEqualByComparingTo("12");
        assertThat(l.at("/data/loan/emi").decimalValue()).isEqualByComparingTo(emi12.amount());
        JsonNode sched = j.body(mvc.perform(get(base + "/schedule").header("Authorization", ops)));
        assertThat(sched.at("/data/0/emi").decimalValue()).isEqualByComparingTo(emi12.amount());
        mvc.perform(post(base + "/roi-reset").header("Authorization", ops).contentType(JSON).content("{}"))
                .andExpect(jsonPath("$.data.result").value("NO_CHANGE"));
        JsonNode mod = j.body(mvc.perform(get(base + "/modifications").header("Authorization", ops))).at("/data/0");
        assertThat(mod.get("type").asText()).isEqualTo("ROI_RESET_CHANGE_EMI");
        assertThat(mod.get("old_roi").decimalValue()).isEqualByComparingTo("11.5");
        assertThat(mod.get("new_roi").decimalValue()).isEqualByComparingTo("12");

        // next day the benchmark falls to 4.00: bulk run keeps the EMI and shortens the tenure (ROI 9.00)
        assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
        approve(accounts, rate(admin, bmk, "4.00", businessDate.today().toString()));
        JsonNode run = j.body(mvc.perform(post("/api/v1/lms/roi-resets/run").header("Authorization", ops).contentType(JSON)
                .content("{\"benchmark\":\"" + bmk + "\",\"option\":\"CHANGE_TENURE\"}")).andExpect(status().isOk()));
        assertThat(run.at("/data/reset").asInt()).isEqualTo(1);
        assertThat(run.at("/data/failed").size()).isZero();
        l = j.body(mvc.perform(get(base).header("Authorization", ops)));
        assertThat(l.at("/data/loan/roi").decimalValue()).isEqualByComparingTo("9");
        assertThat(l.at("/data/loan/emi").decimalValue()).isEqualByComparingTo(emi12.amount());
        assertThat(l.at("/data/loan/tenureMonths").asInt()).isLessThan(36);
        assertThat(j.body(mvc.perform(get("/api/v1/admin/benchmark-rates?benchmark=" + bmk).header("Authorization", accounts)))
                .at("/data").size()).isEqualTo(3);
    }

    private long rate(String admin, String bmk, String rate, String from) throws Exception {
        return j.body(mvc.perform(post("/api/v1/admin/benchmark-rates").header("Authorization", admin).contentType(JSON)
                .content("{\"benchmark\":\"" + bmk + "\",\"rate\":" + rate + ",\"effectiveFrom\":\"" + from
                        + "\",\"remarks\":\"RBI policy\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.status").value("PENDING"))).at("/data/id").asLong();
    }

    private void approve(String accounts, long id) throws Exception {
        mvc.perform(post("/api/v1/admin/benchmark-rates/" + id + "/decision").header("Authorization", accounts).contentType(JSON)
                .content("{\"action\":\"APPROVE\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("APPROVED"));
    }
}
