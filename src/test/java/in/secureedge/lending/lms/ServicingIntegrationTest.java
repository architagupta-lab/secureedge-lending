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
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** Part-prepayment (reduce EMI) -> new schedule version -> foreclosure quote / expiry -> foreclosure -> closure + NOC. */
@TestPropertySource(properties = "secureedge.scheduling.enabled=false")
class ServicingIntegrationTest extends PostgresIntegrationTest {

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
    void prepaymentForeclosureAndClosure() throws Exception {
        j = new LosJourney(mvc, json);
        ops = j.login("ops");
        long appId = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), LosJourney.pan("4321"));
        j.toCreditAssessment(appId);
        j.completeCredit(appId);
        j.submitUnderwriting(appId, "300000", 36);
        j.sanctionToReady(appId, sms, esign);
        long loanId = j.loanFor(appId);
        String base = "/api/v1/lms/loan-accounts/" + loanId;
        mvc.perform(post(base + "/disbursals").header("Authorization", ops).header("Idempotency-Key", "SV-" + appId)
                .contentType(JSON).content("{\"mode\":\"NEFT\"}")).andExpect(status().isAccepted());
        drainOutbox(outbox, jdbc);
        LocalDate firstDue = LocalDate.parse(loan(base).at("/data/loan/firstEmiDate").asText());
        while (!businessDate.today().isAfter(firstDue)) {
            assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
        }
        payAll(base);

        // part-prepayment 50,000 reduce EMI: 2% charge (1,000) + 18% GST (180) first, 48,820 to principal
        mvc.perform(post(base + "/prepayments").header("Authorization", ops).header("Idempotency-Key", "PRE-" + appId)
                .contentType(JSON).content("{\"amount\":50000,\"option\":\"REDUCE_EMI\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.principalReduced").value(48820.00))
                .andExpect(jsonPath("$.data.remainingInstallments").value(35));
        JsonNode l = loan(base);
        BigDecimal principal = l.at("/data/balances/principalOutstanding").decimalValue();
        Money expectedEmi = EmiCalculator.emi(Money.of(principal), Rate.of("11.5"), 35, EmiCalculator.EmiRounding.NEAREST_RUPEE);
        assertThat(l.at("/data/loan/emi").decimalValue()).isEqualByComparingTo(expectedEmi.amount());
        assertThat(l.at("/data/loan/emi").decimalValue()).isLessThan(new BigDecimal("9893"));
        mvc.perform(post(base + "/prepayments").header("Authorization", ops).header("Idempotency-Key", "PRE-" + appId)
                .contentType(JSON).content("{\"amount\":50000,\"option\":\"REDUCE_EMI\"}")).andExpect(jsonPath("$.data.replay").value(true));
        JsonNode sched = j.body(mvc.perform(get(base + "/schedule").header("Authorization", ops)));
        assertThat(sched.at("/data/0/installment_no").asInt()).isEqualTo(2);
        assertThat(sched.at("/data/0/emi").decimalValue()).isEqualByComparingTo(expectedEmi.amount());
        assertThat(sched.at("/data").size()).isEqualTo(35);
        assertThat(j.body(mvc.perform(get(base + "/modifications").header("Authorization", ops))).at("/data/0/type").asText())
                .isEqualTo("PART_PREPAYMENT_REDUCE_EMI");

        // next demand uses the new EMI
        LocalDate secondDue = LocalDate.parse(sched.at("/data/0/due_date").asText());
        while (!businessDate.today().isAfter(secondDue)) {
            assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
        }
        JsonNode due2 = loan(base).at("/data/openDues/0");
        assertThat(due2.get("interestOutstanding").decimalValue().add(due2.get("principalOutstanding").decimalValue()))
                .isEqualByComparingTo(expectedEmi.amount());
        payAll(base);

        // a quote is valid only on its date
        long stale = j.body(mvc.perform(post(base + "/foreclosure-quote").header("Authorization", ops))).at("/data/id").asLong();
        assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
        assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
        mvc.perform(post(base + "/foreclosure").header("Authorization", ops).header("Idempotency-Key", "FX-" + appId)
                .contentType(JSON).content("{\"quoteId\":" + stale + ",\"amount\":500000,\"mode\":\"NEFT\"}"))
                .andExpect(jsonPath("$.code").value("SRV-102"));

        // fresh quote: principal + broken interest (days since last due) + 4% + 18% GST
        JsonNode q = j.body(mvc.perform(post(base + "/foreclosure-quote").header("Authorization", ops)));
        BigDecimal p = loan(base).at("/data/balances/principalOutstanding").decimalValue();
        long days = ChronoUnit.DAYS.between(secondDue, businessDate.today());
        BigDecimal interest = p.multiply(new BigDecimal("11.5")).multiply(BigDecimal.valueOf(days)).divide(new BigDecimal("36500"), 2, RoundingMode.HALF_UP);
        BigDecimal charge = p.multiply(new BigDecimal("4")).divide(new BigDecimal("100"), 0, RoundingMode.HALF_UP);
        BigDecimal gst = charge.multiply(new BigDecimal("0.18")).setScale(2, RoundingMode.HALF_UP);
        assertThat(q.at("/data/interest_days").asLong()).isEqualTo(days);
        assertThat(q.at("/data/broken_interest").decimalValue()).isEqualByComparingTo(interest);
        assertThat(q.at("/data/total").decimalValue()).isEqualByComparingTo(p.add(interest).add(charge).add(gst));

        BigDecimal pay = q.at("/data/total").decimalValue().add(new BigDecimal("100"));
        mvc.perform(post(base + "/foreclosure").header("Authorization", ops).header("Idempotency-Key", "FX2-" + appId)
                .contentType(JSON).content("{\"quoteId\":" + q.at("/data/id").asLong() + ",\"amount\":" + pay
                        + ",\"mode\":\"NEFT\",\"externalRef\":\"FCLUTR" + appId + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("USED"));

        l = loan(base);
        assertThat(l.at("/data/loan/status").asText()).isEqualTo("CLOSED");
        assertThat(l.at("/data/balances/principalOutstanding").decimalValue()).isEqualByComparingTo("0");
        assertThat(l.at("/data/balances/interestDue").decimalValue()).isEqualByComparingTo("0");
        assertThat(l.at("/data/balances/chargesDue").decimalValue()).isEqualByComparingTo("0");
        assertThat(l.at("/data/balances/excess").decimalValue()).isEqualByComparingTo("100");
        JsonNode c = j.body(mvc.perform(get(base + "/closure").header("Authorization", ops)));
        assertThat(c.at("/data/reason").asText()).isEqualTo("FORECLOSED");
        assertThat(c.at("/data/documents_release_due").asText()).isEqualTo(businessDate.today().plusDays(30).toString());
        assertThat(c.at("/data/excess_refund").decimalValue()).isEqualByComparingTo("100");
        byte[] pdf = mvc.perform(get(base + "/noc").header("Authorization", ops)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (PDDocument d = org.apache.pdfbox.Loader.loadPDF(pdf)) {
            assertThat(new PDFTextStripper().getText(d)).contains("No Objection Certificate", l.at("/data/loan/loanNo").asText());
        }
        assertThat(jdbc.queryForObject("select count(*) from int_api_log where system='MANDATE_MOCK' and endpoint='cancel'", Long.class)).isPositive();
        String tasks = j.body(mvc.perform(get("/api/v1/tasks/my").header("Authorization", ops))).toString();
        assertThat(tasks).contains("DOCUMENT_RELEASE").contains("EXCESS_REFUND");
        assertThat(sms.lastMessage("9812340007")).contains("is closed");

        // excess refund to the verified account via CBS outbox (idempotent)
        mvc.perform(post(base + "/refunds").header("Authorization", ops).header("Idempotency-Key", "RFD-" + appId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("INITIATED"));
        drainOutbox(outbox, jdbc);
        mvc.perform(post(base + "/refunds").header("Authorization", ops).header("Idempotency-Key", "RFD-" + appId))
                .andExpect(jsonPath("$.data.status").value("SUCCESS"));
        assertThat(loan(base).at("/data/balances/excess").decimalValue()).isEqualByComparingTo("0");
        assertThat(j.body(mvc.perform(get("/api/v1/tasks/my").header("Authorization", ops))).toString()).doesNotContain("EXCESS_REFUND");

        mvc.perform(post(base + "/closure/documents-released").header("Authorization", ops).contentType(JSON)
                .content("{\"remarks\":\"Originals handed over, CERSAI charge satisfied\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.releaseDelayDays").value(0));
        assertThat(eod.run("t").status()).isEqualTo("COMPLETED"); // closed loans are skipped by every job
        assertThat(jdbc.queryForObject("""
                select count(*) from (select txn_ref from acc_gl_entry group by txn_ref
                having sum(case when dr_cr='DR' then amount else 0 end) <> sum(case when dr_cr='CR' then amount else 0 end)) x""",
                Long.class)).isZero();
    }

    private void payAll(String base) throws Exception {
        JsonNode l = loan(base);
        BigDecimal due = l.at("/data/balances/chargesDue").decimalValue();
        for (JsonNode d : l.at("/data/openDues")) {
            due = due.add(d.get("interestOutstanding").decimalValue()).add(d.get("principalOutstanding").decimalValue());
        }
        if (due.signum() > 0) {
            mvc.perform(post(base + "/receipts").header("Authorization", ops).header("Idempotency-Key", "SVR-" + base.hashCode() + "-" + (++seq))
                    .contentType(JSON).content("{\"amount\":" + due + ",\"mode\":\"CASH\"}")).andExpect(status().isCreated());
        }
    }

    private JsonNode loan(String base) throws Exception {
        return j.body(mvc.perform(get(base).header("Authorization", ops)));
    }
}
