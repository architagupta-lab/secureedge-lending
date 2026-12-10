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

/** Task 30 - EMI due-date change: request with preview (maker) -> approve (checker) -> new schedule version. */
@TestPropertySource(properties = "secureedge.scheduling.enabled=false")
class DueDateChangeIntegrationTest extends PostgresIntegrationTest {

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
    void dueDateMovesFromThe5thToThe15th() throws Exception {
        j = new LosJourney(mvc, json);
        ops = j.login("ops");
        String bm = j.login("bm");
        long appId = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), LosJourney.pan("4321"));
        j.toCreditAssessment(appId);
        j.completeCredit(appId);
        j.submitUnderwriting(appId, "300000", 36);
        j.sanctionToReady(appId, sms, esign);
        long loanId = j.loanFor(appId);
        String base = "/api/v1/lms/loan-accounts/" + loanId;
        mvc.perform(post(base + "/disbursals").header("Authorization", ops).header("Idempotency-Key", "DD-" + appId)
                .contentType(JSON).content("{\"mode\":\"NEFT\"}")).andExpect(status().isAccepted());
        drainOutbox(outbox, jdbc);
        LocalDate firstDue = LocalDate.parse(loan(base).at("/data/loan/firstEmiDate").asText());
        while (!businessDate.today().isAfter(firstDue)) {
            assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
        }
        // dues outstanding -> refused
        mvc.perform(post(base + "/due-date-change-requests").header("Authorization", ops).contentType(JSON)
                .content("{\"newEmiDay\":15,\"reason\":\"Salary now credited on the 12th\"}"))
                .andExpect(jsonPath("$.code").value("SRV-111"));
        payAll(base);
        JsonNode before = loan(base);
        BigDecimal emi = before.at("/data/loan/emi").decimalValue();
        BigDecimal principal = before.at("/data/balances/principalOutstanding").decimalValue();
        LocalDate oldNext = firstDue.plusMonths(1);

        mvc.perform(post(base + "/due-date-change-requests").header("Authorization", ops).contentType(JSON)
                .content("{\"newEmiDay\":5,\"reason\":\"Salary now credited on the 12th\"}"))
                .andExpect(jsonPath("$.code").value("SRV-112"));
        JsonNode req = j.body(mvc.perform(post(base + "/due-date-change-requests").header("Authorization", ops).contentType(JSON)
                .content("{\"newEmiDay\":15,\"reason\":\"Salary now credited on the 12th\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.status").value("REQUESTED")));
        long rid = req.at("/data/id").asLong();
        LocalDate newNext = oldNext.withDayOfMonth(15);
        long shift = java.time.temporal.ChronoUnit.DAYS.between(oldNext, newNext);
        BigDecimal adj = principal.multiply(new BigDecimal("11.5")).multiply(BigDecimal.valueOf(shift))
                .divide(new BigDecimal("36500"), 2, java.math.RoundingMode.HALF_UP);
        assertThat(req.at("/data/old_next_due").asText()).isEqualTo(oldNext.toString());
        assertThat(req.at("/data/new_next_due").asText()).isEqualTo(newNext.toString());
        assertThat(req.at("/data/shift_days").asLong()).isEqualTo(shift);
        assertThat(req.at("/data/interest_adjustment").decimalValue()).isEqualByComparingTo(adj);
        assertThat(req.at("/data/first_instalment").decimalValue()).isEqualByComparingTo(emi.add(adj));
        mvc.perform(post(base + "/due-date-change-requests").header("Authorization", ops).contentType(JSON)
                .content("{\"newEmiDay\":20,\"reason\":\"Second request same loan\"}"))
                .andExpect(jsonPath("$.code").value("SRV-113"));

        mvc.perform(post(base + "/due-date-change-requests/" + rid + "/decision").header("Authorization", ops).contentType(JSON)
                .content("{\"action\":\"APPROVE\"}")).andExpect(status().isForbidden());
        mvc.perform(post(base + "/due-date-change-requests/" + rid + "/decision").header("Authorization", bm).contentType(JSON)
                .content("{\"action\":\"APPROVE\",\"remarks\":\"Salary slip checked\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("APPROVED"));

        JsonNode sched = j.body(mvc.perform(get(base + "/schedule").header("Authorization", ops)));
        assertThat(sched.at("/data/0/installment_no").asInt()).isEqualTo(2);
        assertThat(sched.at("/data/0/due_date").asText()).isEqualTo(newNext.toString());
        assertThat(sched.at("/data/0/emi").decimalValue()).isEqualByComparingTo(emi.add(adj));
        assertThat(sched.at("/data/1/due_date").asText()).isEqualTo(newNext.plusMonths(1).toString());
        assertThat(sched.at("/data/1/emi").decimalValue()).isEqualByComparingTo(emi);
        assertThat(sched.at("/data").size()).isEqualTo(35);
        assertThat(j.body(mvc.perform(get(base + "/modifications").header("Authorization", ops))).at("/data/0/type").asText())
                .isEqualTo("DUE_DATE_CHANGE");

        // nothing falls due on the old date; the first demand on the new date includes the adjustment
        while (!businessDate.today().isAfter(oldNext)) {
            assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
        }
        assertThat(loan(base).at("/data/openDues").size()).isZero();
        while (!businessDate.today().isAfter(newNext)) {
            assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
        }
        JsonNode due = loan(base).at("/data/openDues/0");
        assertThat(due.get("dueDate").asText()).isEqualTo(newNext.toString());
        assertThat(due.get("interestOutstanding").decimalValue().add(due.get("principalOutstanding").decimalValue()))
                .isEqualByComparingTo(emi.add(adj));
        assertThat(j.body(mvc.perform(get(base + "/due-date-change-requests").header("Authorization", ops))).at("/data").size())
                .isEqualTo(1);
    }

    private void payAll(String base) throws Exception {
        JsonNode l = loan(base);
        BigDecimal due = l.at("/data/balances/chargesDue").decimalValue();
        for (JsonNode d : l.at("/data/openDues")) {
            due = due.add(d.get("interestOutstanding").decimalValue()).add(d.get("principalOutstanding").decimalValue());
        }
        if (due.signum() > 0) {
            mvc.perform(post(base + "/receipts").header("Authorization", ops).header("Idempotency-Key", "DDR-" + base.hashCode() + "-" + (++seq))
                    .contentType(JSON).content("{\"amount\":" + due + ",\"mode\":\"CASH\"}")).andExpect(status().isCreated());
        }
    }

    private JsonNode loan(String base) throws Exception {
        return j.body(mvc.perform(get(base).header("Authorization", ops)));
    }
}
