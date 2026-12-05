package in.secureedge.lending.lms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.batch.api.EodApi;
import in.secureedge.lending.platform.integration.api.OutboxApi;
import in.secureedge.lending.platform.integration.client.esign.MockEsignAdapter;
import in.secureedge.lending.platform.integration.client.sms.MockSmsAdapter;
import in.secureedge.lending.support.LosJourney;
import in.secureedge.lending.support.LosJourney.NewApp;
import in.secureedge.lending.support.PostgresIntegrationTest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * IRACP end to end with two loans of one borrower: loan 1 unpaid (SMA-0 -> 1 -> 2 -> NPA), loan 2 paid on time.
 * Borrower-level NPA, income reversal, suspense for NPA interest, month-end provision, cash-basis recognition,
 * upgrade only when all arrears are cleared.
 */
@TestPropertySource(properties = "secureedge.scheduling.enabled=false")
class AssetClassificationIntegrationTest extends PostgresIntegrationTest {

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
    private int receiptSeq;

    @Test
    void borrowerLevelNpaProvisionAndUpgrade() throws Exception {
        j = new LosJourney(mvc, json);
        ops = j.login("ops");
        String pan = LosJourney.pan("4321");
        long loan1 = disbursedLoan(pan);
        long loan2 = disbursedLoan(pan); // same borrower (customer de-duplicated by PAN)
        assertThat(jdbc.queryForObject("select count(distinct customer_id) from lms_loan_account where id in (?, ?)",
                Long.class, loan1, loan2)).isEqualTo(1L);

        Set<String> seen = new LinkedHashSet<>();
        int days = 0;
        while (!"NPA".equals(loan(loan1).at("/data/loan/status").asText())) {
            assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
            payAll(loan2); // borrower keeps loan 2 current
            seen.add(loan(loan1).at("/data/loan/assetClass").asText());
            assertThat(++days).isLessThan(200);
        }
        assertThat(seen).containsSubsequence("STANDARD", "SMA_0", "SMA_1", "SMA_2", "SUB_STANDARD");
        JsonNode l1 = loan(loan1);
        JsonNode l2 = loan(loan2);
        assertThat(l1.at("/data/loan/dpd").asInt()).isEqualTo(91);
        assertThat(l2.at("/data/loan/dpd").asInt()).isZero();
        assertThat(l2.at("/data/loan/assetClass").asText()).as("borrower level").isEqualTo("SUB_STANDARD");
        assertThat(l2.at("/data/loan/npaDate").asText()).isEqualTo(l1.at("/data/loan/npaDate").asText());
        String loanNo1 = l1.at("/data/loan/loanNo").asText();
        BigDecimal reversed = jdbc.queryForObject("""
                select coalesce(sum(amount), 0) from acc_gl_entry where txn_ref like ? and logical_account = 'INTEREST_SUSPENSE'""",
                BigDecimal.class, "NPAREV-" + loanNo1 + "%");
        assertThat(reversed).as("unrealised interest moved to suspense").isEqualByComparingTo(l1.at("/data/balances/interestDue").decimalValue());
        JsonNode pf = j.body(mvc.perform(get("/api/v1/lms/portfolio/asset-quality").header("Authorization", j.login("accounts"))));
        assertThat(pf.at("/data/grossNpa").decimalValue()).isPositive();

        // through the next month-end: provision at 25% (unsecured sub-standard); new EMI interest goes to suspense
        while (jdbc.queryForObject("select count(*) from lms_provision where loan_account_id = ? and asset_class = 'SUB_STANDARD'",
                Long.class, loan1) == 0) {
            assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
            payAll(loan2);
            assertThat(++days).isLessThan(260);
        }
        var prov = jdbc.queryForMap("""
                select exposure, provision, unsecured_portion from lms_provision where loan_account_id = ? and asset_class = 'SUB_STANDARD'
                order by as_of_date limit 1""", loan1);
        assertThat((BigDecimal) prov.get("provision")).isEqualByComparingTo(
                ((BigDecimal) prov.get("exposure")).multiply(new BigDecimal("0.25")).setScale(2, RoundingMode.HALF_UP));
        assertThat(jdbc.queryForObject("""
                select count(*) from acc_gl_entry where txn_ref like ? and logical_account = 'PROVISION_EXPENSE' and dr_cr = 'DR'""",
                Long.class, "PROV-" + loanNo1 + "%")).isPositive();
        while (jdbc.queryForObject("""
                select count(*) from acc_gl_entry g where g.txn_ref like ? and g.logical_account = 'INTEREST_SUSPENSE' and g.dr_cr = 'CR'""",
                Long.class, "DUE-" + loanNo1 + "%") == 0) {
            assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
            payAll(loan2);
            assertThat(++days).isLessThan(300);
        }

        // borrower clears every arrear of loan 1: collected interest recognised from suspense; upgrade next EOD
        payAll(loan1);
        assertThat(jdbc.queryForObject("select count(*) from acc_gl_entry where txn_ref like 'NPAINC-%' and logical_account = 'INTEREST_INCOME'",
                Long.class)).isPositive();
        assertThat(eod.run("t").status()).isEqualTo("COMPLETED");
        payAll(loan2);
        l1 = loan(loan1);
        l2 = loan(loan2);
        assertThat(l1.at("/data/loan/assetClass").asText()).isEqualTo("STANDARD");
        assertThat(l1.at("/data/loan/status").asText()).isEqualTo("ACTIVE");
        assertThat(l1.at("/data/loan/npaDate").isNull() || l1.at("/data/loan/npaDate").isMissingNode()).as("NPA date cleared").isTrue();
        assertThat(l2.at("/data/loan/assetClass").asText()).isEqualTo("STANDARD");
        assertThat(jdbc.queryForObject("""
                select count(*) from (select txn_ref from acc_gl_entry group by txn_ref
                having sum(case when dr_cr='DR' then amount else 0 end) <> sum(case when dr_cr='CR' then amount else 0 end)) x""",
                Long.class)).isZero();
    }

    private long disbursedLoan(String pan) throws Exception {
        long appId = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), pan);
        j.toCreditAssessment(appId);
        j.completeCredit(appId);
        j.submitUnderwriting(appId, "300000", 36);
        j.sanctionToReady(appId, sms, esign);
        long loanId = j.loanFor(appId);
        mvc.perform(post("/api/v1/lms/loan-accounts/" + loanId + "/disbursals").header("Authorization", ops)
                .header("Idempotency-Key", "AQ-" + appId).contentType(JSON).content("{\"mode\":\"NEFT\"}"))
                .andExpect(status().isAccepted());
        drainOutbox(outbox, jdbc);
        assertThat(loan(loanId).at("/data/loan/status").asText()).isEqualTo("ACTIVE");
        return loanId;
    }

    /** Pays every open due + charge of the loan (no-op when nothing is due). */
    private void payAll(long loanId) throws Exception {
        JsonNode l = loan(loanId);
        BigDecimal due = l.at("/data/balances/chargesDue").decimalValue();
        for (JsonNode d : l.at("/data/openDues")) {
            due = due.add(d.get("interestOutstanding").decimalValue()).add(d.get("principalOutstanding").decimalValue());
        }
        if (due.signum() > 0) {
            mvc.perform(post("/api/v1/lms/loan-accounts/" + loanId + "/receipts").header("Authorization", ops)
                    .header("Idempotency-Key", "AQR-" + loanId + "-" + (++receiptSeq)).contentType(JSON)
                    .content("{\"amount\":" + due + ",\"mode\":\"CASH\"}")).andExpect(status().isCreated());
        }
    }

    private JsonNode loan(long id) throws Exception {
        return j.body(mvc.perform(get("/api/v1/lms/loan-accounts/" + id).header("Authorization", ops)));
    }
}
