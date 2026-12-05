package in.secureedge.lending.lms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.batch.api.EodApi;
import in.secureedge.lending.platform.common.finance.EmiCalculator;
import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.common.money.Rate;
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

/** Restructure (capitalisation, interest-only months, downgrade, monitoring) and LOSS / write-off / recovery. */
@TestPropertySource(properties = "secureedge.scheduling.enabled=false")
class RestructureWriteOffIntegrationTest extends PostgresIntegrationTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockSmsAdapter sms;
    @Autowired MockEsignAdapter esign;
    @Autowired OutboxApi outbox;
    @Autowired EodApi eod;

    private LosJourney j;
    private String ops;

    @Test
    void restructureAndWriteOff() throws Exception {
        j = new LosJourney(mvc, json);
        ops = j.login("ops");
        String bm = j.login("bm");
        String accounts = j.login("accounts");
        long a = disbursed(LosJourney.pan("4321"), "RA");
        long b = disbursed(LosJourney.pan("4321"), "RB");

        while (loan(a).at("/data/loan/dpd").asInt() < 31) {
            runEod();
        }
        // ---- restructure loan A
        JsonNode before = loan(a);
        BigDecimal principalAfter = before.at("/data/balances/principalOutstanding").decimalValue()
                .add(before.at("/data/balances/interestDue").decimalValue());
        String baseA = "/api/v1/lms/loan-accounts/" + a;
        JsonNode req = j.body(mvc.perform(post(baseA + "/restructure-requests").header("Authorization", ops).contentType(JSON)
                .content("{\"roi\":10.5,\"amortisingInstallments\":40,\"interestOnlyMonths\":2,\"reason\":\"Job loss, new job from next month\"}"))
                .andExpect(status().isOk()));
        Money expectedEmi = EmiCalculator.emi(Money.of(principalAfter), Rate.of("10.5"), 40, EmiCalculator.EmiRounding.NEAREST_RUPEE);
        assertThat(req.at("/data/preview_emi").decimalValue()).isEqualByComparingTo(expectedEmi.amount());
        long rid = req.at("/data/id").asLong();
        mvc.perform(post(baseA + "/restructure-requests/" + rid + "/approve").header("Authorization", ops)).andExpect(status().isForbidden());
        mvc.perform(post(baseA + "/restructure-requests/" + rid + "/approve").header("Authorization", bm)).andExpect(status().isOk());
        JsonNode la = loan(a);
        assertThat(la.at("/data/loan/status").asText()).isEqualTo("RESTRUCTURED");
        assertThat(la.at("/data/loan/assetClass").asText()).as("standard account downgraded on restructure").isEqualTo("SUB_STANDARD");
        assertThat(la.at("/data/balances/principalOutstanding").decimalValue()).isEqualByComparingTo(principalAfter);
        assertThat(la.at("/data/balances/interestDue").decimalValue()).isEqualByComparingTo("0");
        assertThat(la.at("/data/openDues").size()).isZero();
        JsonNode sched = j.body(mvc.perform(get(baseA + "/schedule").header("Authorization", ops)));
        assertThat(sched.at("/data/0/principal").decimalValue()).as("interest-only month 1").isEqualByComparingTo("0");
        assertThat(sched.at("/data/1/principal").decimalValue()).as("interest-only month 2").isEqualByComparingTo("0");
        assertThat(sched.at("/data/2/emi").decimalValue()).isEqualByComparingTo(expectedEmi.amount());
        LocalDate amortStart = LocalDate.parse(sched.at("/data/2/due_date").asText());
        assertThat(la.at("/data/loan/monitoringUntil").asText()).isEqualTo(amortStart.plusMonths(12).toString());
        runEod();
        la = loan(a);
        assertThat(la.at("/data/loan/dpd").asInt()).isZero();
        assertThat(la.at("/data/loan/assetClass").asText()).as("no upgrade during monitoring").isEqualTo("SUB_STANDARD");

        // ---- loan B unpaid to NPA, LOSS, write-off, recovery (pay A on time meanwhile)
        while (!"NPA".equals(loan(b).at("/data/loan/status").asText())) {
            runEod();
            payAll(baseA);
        }
        assertThat(loan(a).at("/data/loan/assetClass").asText()).as("still in monitoring").isEqualTo("SUB_STANDARD");
        String baseB = "/api/v1/lms/loan-accounts/" + b;
        long loss = j.body(mvc.perform(post(baseB + "/npa-actions").header("Authorization", accounts).contentType(JSON)
                .content("{\"action\":\"MARK_LOSS\",\"reason\":\"Borrower untraceable, security nil\"}"))).at("/data/requestId").asLong();
        mvc.perform(post(baseB + "/npa-actions/" + loss + "/approve").header("Authorization", accounts)).andExpect(status().isForbidden());
        mvc.perform(post(baseB + "/npa-actions/" + loss + "/approve").header("Authorization", bm)).andExpect(jsonPath("$.data.assetClass").value("LOSS"));
        runEod();
        assertThat(loan(b).at("/data/loan/assetClass").asText()).as("LOSS is sticky").isEqualTo("LOSS");

        JsonNode lb = loan(b);
        BigDecimal p = lb.at("/data/balances/principalOutstanding").decimalValue();
        long wo = j.body(mvc.perform(post(baseB + "/npa-actions").header("Authorization", accounts).contentType(JSON)
                .content("{\"action\":\"WRITE_OFF\",\"reason\":\"Technical write-off, fully provided\"}"))).at("/data/requestId").asLong();
        JsonNode w = j.body(mvc.perform(post(baseB + "/npa-actions/" + wo + "/approve").header("Authorization", bm)).andExpect(status().isOk()));
        assertThat(w.at("/data/writtenOffPrincipal").decimalValue()).isEqualByComparingTo(p);
        lb = loan(b);
        assertThat(lb.at("/data/loan/status").asText()).isEqualTo("WRITTEN_OFF");
        assertThat(lb.at("/data/balances/principalOutstanding").decimalValue()).isEqualByComparingTo("0");
        assertThat(lb.at("/data/balances/interestDue").decimalValue()).isEqualByComparingTo("0");
        assertThat(lb.at("/data/balances/chargesDue").decimalValue()).isEqualByComparingTo("0");
        runEod();
        assertThat(jdbc.queryForObject("select channel from lms_collection_case where loan_account_id = ? and status = 'OPEN'", String.class, b))
                .as("recovery continues after technical write-off").isEqualTo("LEGAL");
        JsonNode rec = j.body(mvc.perform(post(baseB + "/receipts").header("Authorization", ops).header("Idempotency-Key", "REC-" + b)
                .contentType(JSON).content("{\"amount\":10000,\"mode\":\"CASH\"}")).andExpect(status().isCreated()));
        assertThat(rec.at("/data/allocations/0/component").asText()).isEqualTo("RECOVERY");
        assertThat(jdbc.queryForObject("""
                select sum(amount) from acc_gl_entry where logical_account = 'BAD_DEBT_RECOVERED' and dr_cr = 'CR'""", BigDecimal.class))
                .isEqualByComparingTo("10000");
        assertThat(jdbc.queryForObject("""
                select count(*) from (select txn_ref from acc_gl_entry group by txn_ref
                having sum(case when dr_cr='DR' then amount else 0 end) <> sum(case when dr_cr='CR' then amount else 0 end)) x""",
                Long.class)).isZero();
    }

    private void runEod() {
        assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
    }

    private long disbursed(String pan, String tag) throws Exception {
        long appId = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), pan);
        j.toCreditAssessment(appId);
        j.completeCredit(appId);
        j.submitUnderwriting(appId, "300000", 36);
        j.sanctionToReady(appId, sms, esign);
        long loanId = j.loanFor(appId);
        mvc.perform(post("/api/v1/lms/loan-accounts/" + loanId + "/disbursals").header("Authorization", ops)
                .header("Idempotency-Key", tag + appId).contentType(JSON).content("{\"mode\":\"NEFT\"}")).andExpect(status().isAccepted());
        drainOutbox(outbox, jdbc);
        return loanId;
    }

    private int seq;

    private void payAll(String base) throws Exception {
        JsonNode l = j.body(mvc.perform(get(base).header("Authorization", ops)));
        BigDecimal due = l.at("/data/balances/chargesDue").decimalValue();
        for (JsonNode d : l.at("/data/openDues")) {
            due = due.add(d.get("interestOutstanding").decimalValue()).add(d.get("principalOutstanding").decimalValue());
        }
        if (due.signum() > 0) {
            mvc.perform(post(base + "/receipts").header("Authorization", ops).header("Idempotency-Key", "RWP-" + base.hashCode() + "-" + (++seq))
                    .contentType(JSON).content("{\"amount\":" + due + ",\"mode\":\"CASH\"}")).andExpect(status().isCreated());
        }
    }

    private JsonNode loan(long id) throws Exception {
        return j.body(mvc.perform(get("/api/v1/lms/loan-accounts/" + id).header("Authorization", ops)));
    }
}
