package in.secureedge.lending.lms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.lms.loanaccount.service.AccrualGlService;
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
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Task 33: month-end accrual GL (booked at month-end, reversed on the first EOD of the next month, idempotent) and the
 * regulatory returns job (every active return generated once per month-end, history, download, on-demand generation).
 * The loan is taken through real EOD runs, so a month-end on a holiday exercises the catch-up too.
 */
@TestPropertySource(properties = "secureedge.scheduling.enabled=false")
class MonthEndJobsIntegrationTest extends PostgresIntegrationTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockSmsAdapter sms;
    @Autowired MockEsignAdapter esign;
    @Autowired OutboxApi outbox;
    @Autowired EodApi eod;
    @Autowired BusinessDateService businessDate;
    @Autowired AccrualGlService accrualGl;

    private LosJourney j;

    @Test
    void accrualGlIsBookedReversedAndReturnsAreGenerated() throws Exception {
        j = new LosJourney(mvc, json);
        String ops = j.login("ops");
        long appId = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), LosJourney.pan("4321"));
        j.toCreditAssessment(appId);
        j.completeCredit(appId);
        j.submitUnderwriting(appId, "300000", 36);
        j.sanctionToReady(appId, sms, esign);
        long loanId = j.loanFor(appId);
        mvc.perform(post("/api/v1/lms/loan-accounts/" + loanId + "/disbursals").header("Authorization", ops)
                .header("Idempotency-Key", "ME-" + appId).contentType(JSON).content("{\"mode\":\"NEFT\"}")).andExpect(status().isAccepted());
        drainOutbox(outbox, jdbc);
        String loanNo = jdbc.queryForObject("select loan_no from lms_loan_account where id = ?", String.class, loanId);

        // run EOD until the first month-end has been booked for this loan (a holiday month-end is caught up next day)
        int guard = 0;
        while (count("select count(*) from lms_accrual_gl where loan_account_id = ?", loanId) == 0) {
            assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
            assertThat(++guard).isLessThan(60);
        }
        Map<String, Object> row = jdbc.queryForMap("select id, as_of, amount, txn_ref, reversed_on from lms_accrual_gl where loan_account_id = ?",
                loanId);
        LocalDate asOf = ((java.sql.Date) row.get("as_of")).toLocalDate();
        BigDecimal booked = (BigDecimal) row.get("amount");
        assertThat(asOf).as("a month-end").isEqualTo(asOf.withDayOfMonth(asOf.lengthOfMonth()));
        assertThat(row.get("txn_ref")).isEqualTo("ACR-" + loanNo + "-" + asOf);
        assertThat(row.get("reversed_on")).isNull();
        // one month of interest on 3 lakh at the card rate is about 2,700-3,300: accrued-not-due is more than 0 and less than that
        assertThat(booked).isPositive().isLessThan(new BigDecimal("4000"));
        assertThat(glSum(loanNo, "INTEREST_ACCRUED", "DR", "ACR-")).isEqualByComparingTo(booked);
        assertThat(glSum(loanNo, "INTEREST_INCOME", "CR", "ACR-")).isEqualByComparingTo(booked);
        assertThat(glDate("ACR-" + loanNo + "-" + asOf)).as("value date is the month-end").isEqualTo(asOf);

        // idempotent: booking the same month-end again changes nothing
        accrualGl.postMonthEnd(loanId, asOf, businessDate.today());
        assertThat(count("select count(*) from lms_accrual_gl where loan_account_id = ?", loanId)).isEqualTo(1);
        assertThat(count("select count(*) from acc_gl_entry where txn_ref = ?", "ACR-" + loanNo + "-" + asOf)).isEqualTo(2);

        // accounts can see what was booked
        JsonNode sum = j.body(mvc.perform(get("/api/v1/lms/month-end/accrual-gl?asOf=" + asOf).header("Authorization", j.login("accounts")))
                .andExpect(status().isOk()));
        assertThat(sum.at("/data/loans").asLong()).isPositive();
        assertThat(sum.at("/data/booked").decimalValue()).isGreaterThanOrEqualTo(booked);
        mvc.perform(get("/api/v1/lms/month-end/accrual-gl?asOf=" + asOf).header("Authorization", j.login("maker"))).andExpect(status().isForbidden());

        // regulatory returns: every active return generated once for this month-end and readable
        assertThat(count("select count(*) from rpt_regulatory_return_run r join rpt_report_request q on q.id = r.request_id "
                + "where r.as_of = ? and q.status = 'READY'", asOf)).isEqualTo(4);
        assertThat(count("select count(*) from rpt_regulatory_return_run where as_of = ?", asOf)).isEqualTo(4);
        String accounts = j.login("accounts");
        JsonNode catalogue = j.body(mvc.perform(get("/api/v1/lms/regulatory-returns").header("Authorization", accounts))
                .andExpect(status().isOk()));
        assertThat(catalogue.at("/data").size()).isEqualTo(4);
        assertThat(catalogue.toString()).contains("CRILC_SMA", "PROVISIONING", "NPA_MOVEMENT", "PORTFOLIO");
        JsonNode runs = j.body(mvc.perform(get("/api/v1/lms/regulatory-returns/PROVISIONING/runs").header("Authorization", accounts)));
        long requestId = runs.at("/data/0/request_id").asLong();
        assertThat(runs.at("/data/0/status").asText()).isEqualTo("READY");
        mvc.perform(get("/api/v1/reports/requests/" + requestId + "/download").header("Authorization", accounts)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/lms/regulatory-returns").header("Authorization", j.login("maker"))).andExpect(status().isForbidden());

        // on demand: the same month-end returns the existing run; force makes a new file; bad input is refused
        JsonNode again = j.body(mvc.perform(post("/api/v1/lms/regulatory-returns/PROVISIONING/generate?asOf=" + asOf)
                .header("Authorization", accounts)).andExpect(status().isOk()));
        assertThat(again.at("/data/requestId").asLong()).isEqualTo(requestId);
        JsonNode forced = j.body(mvc.perform(post("/api/v1/lms/regulatory-returns/PROVISIONING/generate?asOf=" + asOf + "&force=true")
                .header("Authorization", accounts)).andExpect(status().isOk()));
        assertThat(forced.at("/data/requestId").asLong()).isNotEqualTo(requestId);
        assertThat(count("select count(*) from rpt_regulatory_return_run r join cfg_regulatory_return c on c.id = r.return_id "
                + "where c.code = 'PROVISIONING' and r.as_of = ?", asOf)).as("still one run per month-end").isEqualTo(1);
        mvc.perform(post("/api/v1/lms/regulatory-returns/NOPE/generate?asOf=" + asOf).header("Authorization", accounts))
                .andExpect(jsonPath("$.code").value("RGR-404"));
        mvc.perform(post("/api/v1/lms/regulatory-returns/PROVISIONING/generate?asOf=" + businessDate.today().plusDays(40))
                .header("Authorization", accounts)).andExpect(jsonPath("$.code").value("RGR-101"));

        // through the first EOD of the next month: the accrual is reversed, and nets to zero in the GL
        guard = 0;
        while (count("select count(*) from lms_accrual_gl where loan_account_id = ? and reversed_on is not null", loanId) == 0) {
            assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
            assertThat(++guard).isLessThan(10);
        }
        LocalDate reversedOn = jdbc.queryForObject("select reversed_on from lms_accrual_gl where loan_account_id = ?", LocalDate.class, loanId);
        assertThat(reversedOn).isAfter(asOf);
        assertThat(reversedOn.getMonth()).isNotEqualTo(asOf.getMonth());
        assertThat(glSum(loanNo, "INTEREST_INCOME", "DR", "ACRREV-")).isEqualByComparingTo(booked);
        assertThat(glSum(loanNo, "INTEREST_ACCRUED", "CR", "ACRREV-")).isEqualByComparingTo(booked);
        assertThat(count("select count(*) from acc_gl_entry where txn_ref = ?", "ACRREV-" + loanNo + "-" + asOf)).isEqualTo(2);
        // reversing again is a no-op
        accrualGl.reverse(jdbc.queryForObject("select id from lms_accrual_gl where loan_account_id = ?", Long.class, loanId), reversedOn);
        assertThat(count("select count(*) from acc_gl_entry where txn_ref = ?", "ACRREV-" + loanNo + "-" + asOf)).isEqualTo(2);
        // the GL batch to CBS carries the month-end entries (value date <= business date, posted by GlPostingJob)
        assertThat(count("select count(*) from acc_gl_entry where txn_ref like ? and posted_to_cbs", "ACR%-" + loanNo + "-%"))
                .isEqualTo(4);
    }

    private long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private BigDecimal glSum(String loanNo, String account, String side, String prefix) {
        return jdbc.queryForObject("select coalesce(sum(amount), 0) from acc_gl_entry where txn_ref like ? and logical_account = ? "
                + "and dr_cr = ?", BigDecimal.class, prefix + loanNo + "-%", account, side);
    }

    private LocalDate glDate(String txnRef) {
        List<LocalDate> d = jdbc.queryForList("select distinct value_date from acc_gl_entry where txn_ref = ?", LocalDate.class, txnRef);
        assertThat(d).hasSize(1);
        return d.get(0);
    }
}
