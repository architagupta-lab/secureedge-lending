package in.secureedge.lending.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.batch.api.EodApi;
import in.secureedge.lending.platform.batch.api.EodJob;
import in.secureedge.lending.platform.integration.api.OutboxApi;
import in.secureedge.lending.platform.integration.client.email.MockEmailAdapter;
import in.secureedge.lending.platform.integration.client.esign.MockEsignAdapter;
import in.secureedge.lending.platform.integration.client.sms.MockSmsAdapter;
import in.secureedge.lending.platform.notification.api.NotificationApi;
import in.secureedge.lending.support.LosJourney;
import in.secureedge.lending.support.LosJourney.NewApp;
import in.secureedge.lending.support.PostgresIntegrationTest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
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
 * Phase 6 EOD hardening: #1 pre-check (pending CBS payout stops EOD), day lock (money postings refused, outbox
 * paused), ops alerts (SMS + e-mail), audited reopen, #11 reminder journey (due - 7 with SMS fallback, missed EMI) sent only
 * 08:00-19:00 IST, #9 stale drafts cancelled.
 */
@TestPropertySource(properties = {"secureedge.scheduling.enabled=false", "secureedge.alerts.sms-mobiles=9000000001",
        "secureedge.alerts.emails=eod-ops@bank.example"})
class EodHardeningIntegrationTest extends PostgresIntegrationTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    static final AtomicBoolean FAIL = new AtomicBoolean();

    static class MutableClock extends Clock {
        private Instant now = Instant.now();

        void setIstHour(int hour) {
            now = ZonedDateTime.ofInstant(Instant.now(), IST).withHour(hour).withMinute(0).toInstant();
        }

        void plusDays(long d) {
            now = now.plus(java.time.Duration.ofDays(d));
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
    static class Config {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock();
        }

        /** Fails after the pre-check (so the day is already locked) while FAIL is set. */
        @Bean
        EodJob failingTestJob() {
            return new EodJob() {
                public int order() { return 15; }
                public String name() { return "TestFailingJob"; }
                public List<Long> items(LocalDate d) { return List.of(0L); }
                public void process(Long i, LocalDate d) {
                    if (FAIL.get()) {
                        throw new IllegalStateException("simulated job failure");
                    }
                }
            };
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockSmsAdapter sms;
    @Autowired MockEmailAdapter mail;
    @Autowired MockEsignAdapter esign;
    @Autowired OutboxApi outbox;
    @Autowired EodApi eod;
    @Autowired in.secureedge.lending.platform.communication.api.CommunicationApi communication;
    @Autowired BusinessDateService businessDate;
    @Autowired NotificationApi notifications;
    @Autowired MutableClock clock;

    @Test
    void eodHardening() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        String ops = j.login("ops");
        clock.setIstHour(10);

        // a disbursed loan for postings and reminders; a stale draft
        long appId = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), LosJourney.pan("4321"));
        j.toCreditAssessment(appId);
        j.completeCredit(appId);
        j.submitUnderwriting(appId, "300000", 36);
        j.sanctionToReady(appId, sms, esign);
        long loanId = j.loanFor(appId);
        String base = "/api/v1/lms/loan-accounts/" + loanId;
        mvc.perform(post(base + "/disbursals").header("Authorization", ops).header("Idempotency-Key", "EH-" + appId)
                .contentType(JSON).content("{\"mode\":\"NEFT\"}")).andExpect(status().isAccepted());
        drainOutbox(outbox, jdbc);
        long draft = j.create(new NewApp("PL_SALARIED", "100000", 24, "4321", "1990-01-01", "50000"), LosJourney.pan("4321"));
        jdbc.update("update los_application set created_at = now() - interval '40 days', updated_at = null where id = ?", draft);

        // ---- #1 pre-check: a pending CBS payout stops EOD before the lock; ops alerted by SMS and e-mail
        LocalDate day = businessDate.today();
        Long fake = jdbc.queryForObject("""
                insert into int_outbox (aggregate_type, aggregate_id, event_type, payload, status, attempts, next_attempt_at, created_at)
                values ('LMS_REFUND', -1, 'CBS_REFUND', '{}', 'PENDING', 0, now() + interval '1 day', now()) returning id""", Long.class);
        var r = eod.run("t");
        assertThat(r.status()).isEqualTo("FAILED");
        assertThat(r.jobs().get(0).job()).isEqualTo("EodPreCheckJob");
        assertThat(businessDate.today()).isEqualTo(day);
        assertThat(businessDate.isLocked()).as("not locked when the pre-check fails").isFalse();
        assertThat(sms.lastMessage("9000000001")).contains("EodPreCheckJob").contains("CBS payout");
        assertThat(mail.lastMail("eod-ops@bank.example")).contains("EOD failure").contains("CBS payout");
        jdbc.update("update int_outbox set status = 'DONE', done_at = now() where id = ?", fake);

        // ---- a later job fails: the day stays locked - postings refused, outbox paused; reopen needs a reason
        FAIL.set(true);
        assertThat(eod.run("t").status()).isEqualTo("FAILED");
        assertThat(businessDate.isLocked()).isTrue();
        assertThat(businessDate.today()).isEqualTo(day);
        assertThat(sms.lastMessage("9000000001")).contains("TestFailingJob").contains("simulated job failure");
        mvc.perform(post(base + "/receipts").header("Authorization", ops).header("Idempotency-Key", "EHR-" + appId)
                .contentType(JSON).content("{\"amount\":1000,\"mode\":\"CASH\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BAT-102"));
        assertThat(outbox.dispatchDue()).isZero();
        mvc.perform(post("/api/v1/admin/eod/reopen").header("Authorization", ops).contentType(JSON).content("{\"reason\":\"oops\"}"))
                .andExpect(jsonPath("$.code").value("BAT-103"));
        mvc.perform(post("/api/v1/admin/eod/reopen").header("Authorization", ops).contentType(JSON)
                .content("{\"reason\":\"Job fix needs a branch receipt first (ticket OPS-1)\"}")).andExpect(status().isOk());
        assertThat(businessDate.isLocked()).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from aud_audit_log where entity_type = 'EOD' and action = 'DAY_REOPENED'",
                Long.class)).isPositive();
        mvc.perform(post(base + "/receipts").header("Authorization", ops).header("Idempotency-Key", "EHR-" + appId)
                .contentType(JSON).content("{\"amount\":1000,\"mode\":\"CASH\"}")).andExpect(status().isCreated());
        FAIL.set(false);
        assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
        assertThat(businessDate.isLocked()).isFalse();
        assertThat(businessDate.today()).isAfter(day);

        // ---- #9: the 40-day-old draft was cancelled with the system reason
        assertThat(jdbc.queryForObject("select status from los_application where id = ?", String.class, draft)).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("select cancel_reason_code from los_application where id = ?", String.class, draft))
                .isEqualTo("STALE_DRAFT");

        // ---- #11 (Blueprint 16.4): due - 7 reminder queued at EOD for the next morning, sent only inside 08:00-19:00 IST;
        // WhatsApp needs an opt-in, so the step falls back to the DLT SMS
        JsonNode loan = j.body(mvc.perform(get(base).header("Authorization", ops)));
        LocalDate firstDue = LocalDate.parse(loan.at("/data/loan/firstEmiDate").asText());
        String loanNo = loan.at("/data/loan/loanNo").asText();
        while (businessDate.today().isBefore(firstDue.minusDays(8))) {
            assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
        }
        assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("""
                select status from com_message where loan_account_id = ? and template_code = 'EMI_REMINDER' and channel = 'WHATSAPP'""",
                String.class, loanId)).isEqualTo("QUEUED");
        clock.setIstHour(22);
        notifications.dispatchQueued();
        assertThat(communication.dispatchDue()).as("no customer reminder at night").isZero();
        clock.setIstHour(10);
        communication.dispatchDue();
        assertThat(jdbc.queryForObject("""
                select status_reason from com_message where loan_account_id = ? and template_code = 'EMI_REMINDER' and channel = 'WHATSAPP'""",
                String.class, loanId)).isEqualTo("NO_OPT_IN");
        assertThat(jdbc.queryForObject("""
                select status from com_message where loan_account_id = ? and template_code = 'EMI_REMINDER' and channel = 'SMS'""",
                String.class, loanId)).isEqualTo("SENT");
        assertThat(sms.lastMessage("9812340000")).contains(loanNo).contains("is due on " + firstDue);
        assertThat(jdbc.queryForObject("select count(*) from com_message where loan_account_id = ? and content_masked like '%9812340000%'",
                Long.class, loanId)).as("mobile never stored in clear").isZero();

        // ---- first overdue day: missed-EMI SMS once, carrying the grievance officer
        while (j.body(mvc.perform(get(base).header("Authorization", ops))).at("/data/loan/dpd").asInt() == 0) {
            assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
        }
        communication.dispatchDue();
        assertThat(sms.lastMessage("9812340000")).contains("was not received").contains(loanNo).contains("Grievance");
        assertThat(jdbc.queryForObject("select count(*) from com_message where loan_account_id = ? and template_code = 'EMI_MISSED'",
                Long.class, loanId)).isEqualTo(1L);
    }
}
