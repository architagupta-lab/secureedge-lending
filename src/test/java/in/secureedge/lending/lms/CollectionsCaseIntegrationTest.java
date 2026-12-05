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
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Collections: case opened at DPD 1 and allocated (least loaded), agents see allocated cases only, RBI
 * 08:00-19:00 window and daily contact cap, PTP broken, reminders only in the window, reassignment,
 * escalation to field at DPD 31, field receipt, case closed when the loan is current.
 */
@TestPropertySource(properties = "secureedge.scheduling.enabled=false")
class CollectionsCaseIntegrationTest extends PostgresIntegrationTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    /** Controllable wall clock (time of day for the recovery window). */
    static class MutableClock extends Clock {
        private Instant now = ZonedDateTime.of(2026, 12, 1, 10, 0, 0, 0, IST).toInstant();

        void setIstHour(int hour) {
            now = ZonedDateTime.ofInstant(now, IST).withHour(hour).withMinute(0).toInstant();
        }

        @Override
        public ZoneId getZone() {
            return IST;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @TestConfiguration
    static class ClockOverride {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock();
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockSmsAdapter sms;
    @Autowired MockEsignAdapter esign;
    @Autowired OutboxApi outbox;
    @Autowired EodApi eod;
    @Autowired BusinessDateService businessDate;
    @Autowired MutableClock clock;

    /** Every EOD must complete - a failing job must fail the test, not hide behind a stuck business date. */
    private void runEod() {
        assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
    }

    @Test
    void collectionsCaseLifecycle() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        String ops = j.login("ops");
        long appId = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), LosJourney.pan("4321"));
        j.toCreditAssessment(appId);
        j.completeCredit(appId);
        j.submitUnderwriting(appId, "300000", 36);
        j.sanctionToReady(appId, sms, esign);
        long loanId = j.loanFor(appId);
        mvc.perform(post("/api/v1/lms/loan-accounts/" + loanId + "/disbursals").header("Authorization", ops)
                .header("Idempotency-Key", "CC-" + appId).contentType(JSON).content("{\"mode\":\"NEFT\"}"))
                .andExpect(status().isAccepted());
        drainOutbox(outbox, jdbc);
        while (j.body(mvc.perform(get("/api/v1/lms/loan-accounts/" + loanId).header("Authorization", ops))).at("/data/loan/dpd").asInt() == 0) {
            runEod();
        }

        String agent1 = j.login("agent1");
        String agent2 = j.login("agent2");
        String cmgr = j.login("cmgr");
        long agent1Id = jdbc.queryForObject("select id from sec_user where username = 'agent1'", Long.class);
        long agent2Id = jdbc.queryForObject("select id from sec_user where username = 'agent2'", Long.class);
        var kase = jdbc.queryForMap("select id, bucket, channel, assigned_agent from lms_collection_case where loan_account_id = ? and status = 'OPEN'",
                loanId);
        long caseId = ((Number) kase.get("id")).longValue();
        long assigned = ((Number) kase.get("assigned_agent")).longValue();
        assertThat(kase.get("bucket")).isEqualTo("1-30");
        assertThat(kase.get("channel")).isEqualTo("TELE");
        assertThat(assigned).as("least loaded agent").isIn(agent1Id, agent2Id);
        String mine = assigned == agent1Id ? agent1 : agent2;
        String other = assigned == agent1Id ? agent2 : agent1;
        long otherId = assigned == agent1Id ? agent2Id : agent1Id;
        String base = "/api/v1/lms/collections/cases/" + caseId;

        // agents see allocated cases only; no general loan access
        // other overdue loans may share these agents: check THIS case's visibility, not list sizes
        assertThat(j.body(mvc.perform(get("/api/v1/lms/collections/my-cases").header("Authorization", mine))).at("/data").findValuesAsText("id"))
                .contains(String.valueOf(caseId));
        assertThat(j.body(mvc.perform(get("/api/v1/lms/collections/my-cases").header("Authorization", other))).at("/data").findValuesAsText("id"))
                .doesNotContain(String.valueOf(caseId));
        mvc.perform(get(base).header("Authorization", other)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/lms/loan-accounts/" + loanId).header("Authorization", mine)).andExpect(status().isForbidden());
        JsonNode view = j.body(mvc.perform(get(base).header("Authorization", mine)).andExpect(status().isOk()));
        assertThat(view.at("/data/borrowerMobile").asText()).isEqualTo("9812340000");
        assertThat(jdbc.queryForObject("select count(*) from aud_audit_log where entity_type='LMS_COLLECTION' and entity_id=? and action='CONTACT_VIEWED'",
                Long.class, caseId)).isPositive();

        // RBI window: no calls at 21:00 IST; allowed at 10:00; at most 3 contacts a day
        clock.setIstHour(21);
        mvc.perform(post(base + "/activities").header("Authorization", mine).contentType(JSON)
                .content("{\"type\":\"CALL\",\"outcome\":\"NO_ANSWER\"}")).andExpect(jsonPath("$.code").value("COL-101"));
        clock.setIstHour(10);
        for (int i = 0; i < 3; i++) {
            mvc.perform(post(base + "/activities").header("Authorization", mine).contentType(JSON)
                    .content("{\"type\":\"CALL\",\"outcome\":\"NO_ANSWER\"}")).andExpect(status().isOk());
        }
        mvc.perform(post(base + "/activities").header("Authorization", mine).contentType(JSON)
                .content("{\"type\":\"CALL\",\"outcome\":\"NO_ANSWER\"}")).andExpect(jsonPath("$.code").value("COL-102"));
        String ptpDate = businessDate.today().plusDays(2).toString();
        mvc.perform(post(base + "/activities").header("Authorization", mine).contentType(JSON)
                .content("{\"type\":\"PTP\",\"outcome\":\"PROMISED\",\"ptpDate\":\"" + ptpDate + "\",\"ptpAmount\":15000}"))
                .andExpect(status().isOk());

        // reminders: none at night, sent at 10:00
        clock.setIstHour(22);
        assertThat(j.body(mvc.perform(post("/api/v1/lms/collections/reminders/dispatch").header("Authorization", cmgr))).at("/data/sent").asInt()).isZero();
        clock.setIstHour(10);
        assertThat(j.body(mvc.perform(post("/api/v1/lms/collections/reminders/dispatch").header("Authorization", cmgr))).at("/data/sent").asInt()).isPositive();
        // recovery SMS now come from the journey (Blueprint 16.4) and carry the grievance officer (16.5)
        assertThat(sms.lastMessage("9812340000")).contains("overdue").contains("Grievance");

        // promise not kept -> BROKEN; manager reassigns; 31-60 stays with tele-calling + bot, field visit from DPD 61 (Blueprint 16.4)
        for (int i = 0; i < 3; i++) {
            runEod();
        }
        assertThat(jdbc.queryForObject("select ptp_status from lms_collection_activity where case_id = ? and type = 'PTP'", String.class, caseId))
                .isEqualTo("BROKEN");
        // broken promise -> tele-caller follow-up (journey step PTP_BROKEN / HUMAN_CALL)
        clock.setIstHour(10);
        mvc.perform(post("/api/v1/lms/collections/reminders/dispatch").header("Authorization", cmgr)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("""
                select count(*) from wf_task where entity_type = 'LMS_LOAN_CALLBACK' and entity_id = ?""", Long.class, loanId)).isPositive();
        mvc.perform(post(base + "/reassign").header("Authorization", cmgr).contentType(JSON).content("{\"agentId\":" + otherId + "}"))
                .andExpect(status().isOk());
        mvc.perform(get(base).header("Authorization", mine)).andExpect(status().isNotFound());
        mvc.perform(get(base).header("Authorization", other)).andExpect(status().isOk());
        while (j.body(mvc.perform(get("/api/v1/lms/loan-accounts/" + loanId).header("Authorization", ops))).at("/data/loan/dpd").asInt() < 61) {
            runEod();
        }
        assertThat(jdbc.queryForObject("select channel from lms_collection_case where id = ?", String.class, caseId)).isEqualTo("FIELD");
        assertThat(jdbc.queryForObject("select count(*) from lms_collection_activity where case_id = ? and type = 'ESCALATION'", Long.class,
                caseId)).isEqualTo(1L);

        // field receipt by the (new) agent clears the arrears; the case closes at EOD
        JsonNode l = j.body(mvc.perform(get("/api/v1/lms/loan-accounts/" + loanId).header("Authorization", ops)));
        BigDecimal due = l.at("/data/balances/chargesDue").decimalValue();
        for (JsonNode d : l.at("/data/openDues")) {
            due = due.add(d.get("interestOutstanding").decimalValue()).add(d.get("principalOutstanding").decimalValue());
        }
        mvc.perform(post(base + "/receipts").header("Authorization", other).header("Idempotency-Key", "FLD-" + appId).contentType(JSON)
                .content("{\"amount\":" + due + ",\"mode\":\"CASH\"}")).andExpect(status().isOk());
        runEod();
        var closed = jdbc.queryForMap("select status, close_reason from lms_collection_case where id = ?", caseId);
        assertThat(closed.get("status")).isEqualTo("CLOSED");
        assertThat(closed.get("close_reason")).isEqualTo("PAID");
        assertThat(j.body(mvc.perform(get("/api/v1/lms/collections/my-cases").header("Authorization", other))).at("/data").findValuesAsText("id"))
                .doesNotContain(String.valueOf(caseId));
    }
}
