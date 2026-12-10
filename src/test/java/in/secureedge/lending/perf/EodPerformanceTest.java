package in.secureedge.lending.perf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.batch.api.EodApi;
import in.secureedge.lending.platform.integration.api.OutboxApi;
import in.secureedge.lending.platform.integration.client.esign.MockEsignAdapter;
import in.secureedge.lending.platform.integration.client.sms.MockSmsAdapter;
import in.secureedge.lending.support.LosJourney;
import in.secureedge.lending.support.LosJourney.NewApp;
import in.secureedge.lending.support.PostgresIntegrationTest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * EOD performance (Blueprint 14: 1 lakh loans within 2 hours). Not part of the normal build. Run on a DEDICATED,
 * EMPTY database:
 *
 * <pre>TEST_DB_URL=jdbc:postgresql://host/lending_perf mvn test -Dtest=EodPerformanceTest -DexcludedGroups=none -Dperf.loans=100000</pre>
 *
 * One loan is created through the real LOS / disbursal flow, then cloned N times in bulk SQL (each clone has its own
 * borrower, so borrower-level jobs do real work). Three EOD days are timed through the real EodRunner:
 * an ordinary day; the due day (every loan raises a demand, NACH presentation); a month-end with every loan overdue
 * (penal charges, collection cases, provisioning, CIC file) - the worst case. The business date is moved between the
 * three days (the skipped days are not needed for timing). Report: target/perf/eod-perf-report.md.
 */
@Tag("perf")
@TestPropertySource(properties = "secureedge.scheduling.enabled=false")
class EodPerformanceTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockSmsAdapter sms;
    @Autowired MockEsignAdapter esign;
    @Autowired OutboxApi outbox;
    @Autowired EodApi eod;
    @Autowired BusinessDateService businessDate;

    @Test
    void eodAtScale() throws Exception {
        int n = Integer.getInteger("perf.loans", 10_000);
        LosJourney j = new LosJourney(mvc, json);
        String ops = j.login("ops");
        long appId = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), LosJourney.pan("4321"));
        j.toCreditAssessment(appId);
        j.completeCredit(appId);
        j.submitUnderwriting(appId, "300000", 36);
        j.sanctionToReady(appId, sms, esign);
        long base = j.loanFor(appId);
        mvc.perform(post("/api/v1/lms/loan-accounts/" + base + "/disbursals").header("Authorization", ops)
                .header("Idempotency-Key", "PERF-" + appId).contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"NEFT\"}"))
                .andExpect(status().isAccepted());
        drainOutbox(outbox, jdbc);
        assertThat(j.body(mvc.perform(get("/api/v1/lms/loan-accounts/" + base).header("Authorization", ops)))
                .at("/data/loan/status").asText()).isEqualTo("ACTIVE");

        int agents = Integer.getInteger("perf.agents", 50);
        cloneAgents(agents);
        long t0 = System.currentTimeMillis();
        clone(base, n);
        long cloneMs = System.currentTimeMillis() - t0;
        jdbc.execute("analyze");
        long loans = jdbc.queryForObject("select count(*) from lms_loan_account where status = 'ACTIVE'", Long.class);

        LocalDate firstDue = jdbc.queryForObject("select first_emi_date from lms_loan_account where id = ?", LocalDate.class, base);
        StringBuilder report = new StringBuilder("# EOD performance\n\n")
                .append("Loans: ").append(loans).append(" active (1 created through LOS + ").append(n)
                .append(" clones, each with its own borrower); ").append(agents + 2).append(" collection agents. Clone time ")
                .append(cloneMs / 1000).append(" s.\n")
                .append("Machine: ").append(Runtime.getRuntime().availableProcessors()).append(" CPUs, max heap ")
                .append(Runtime.getRuntime().maxMemory() / (1024 * 1024)).append(" MB; PostgreSQL on the same machine.\n\n");

        report.append(day("Ordinary day (accrual, DPD, classification, snapshot)", businessDate.today()));
        setBusinessDate(firstDue);
        report.append(day("Due day - every loan raises its EMI demand and is presented by NACH", firstDue));
        LocalDate monthEnd = firstDue.plusDays(1).withDayOfMonth(firstDue.plusDays(1).lengthOfMonth());
        setBusinessDate(monthEnd.equals(firstDue) ? monthEnd.plusMonths(1) : monthEnd);
        report.append(day("Month-end, every loan overdue - penal charges, collection cases, provisioning, CIC file",
                businessDate.today()));

        Path out = Path.of("target/perf/eod-perf-report.md");
        Files.createDirectories(out.getParent());
        Files.writeString(out, report.toString());
        org.slf4j.LoggerFactory.getLogger(EodPerformanceTest.class).info("EOD performance report:\n{}", report);
    }

    private String day(String title, LocalDate d) {
        long t = System.currentTimeMillis();
        var r = eod.run("perf");
        long ms = System.currentTimeMillis() - t;
        assertThat(r.status()).as("EOD " + d).isEqualTo("COMPLETED");
        List<Map<String, Object>> jobs = jdbc.queryForList("""
                select job_name, processed, failed, extract(epoch from (ended_at - started_at)) as secs
                from bat_job_run where business_date = ? and job_name <> 'TestFailingJob' order by id""", d);
        return "## " + title + " (" + d + ")\n\nTotal **" + String.format("%.1f", ms / 60000.0) + " min**.\n\n"
                + "| Job | Items | Failed | Seconds | Items/s |\n|---|---:|---:|---:|---:|\n"
                + jobs.stream().map(x -> {
                    double secs = ((Number) x.get("secs")).doubleValue();
                    long items = ((Number) x.get("processed")).longValue();
                    return "| " + x.get("job_name") + " | " + items + " | " + x.get("failed") + " | " + String.format("%.1f", secs)
                            + " | " + (secs > 0 ? String.format("%.0f", items / secs) : "-") + " |";
                }).collect(Collectors.joining("\n")) + "\n\n";
    }

    private void setBusinessDate(LocalDate d) {
        jdbc.update("update bat_business_date set status = 'CLOSED', closed_at = now() where status in ('OPEN','EOD')");
        jdbc.update("insert into bat_business_date (business_date, status) values (?, 'OPEN') on conflict (business_date) do update set status = 'OPEN'", d);
    }

    /** Extra collection agents at PAT001 (copies of the seeded agent1), so allocation runs against a realistic team. */
    private void cloneAgents(int count) {
        long agent = jdbc.queryForObject("select id from sec_user where username = 'agent1'", Long.class);
        String uc = cols("sec_user", "id", "username", "email");
        jdbc.update("insert into sec_user (username, email, " + uc + ") select 'perfagent' || g, 'perfagent' || g || '@bank.example', "
                + prefix(uc, "u") + " from sec_user u, generate_series(1, ?) g where u.id = ?", count, agent);
        jdbc.update("""
                insert into sec_user_role (user_id, role_id) select u.id, r.role_id from sec_user u
                join sec_user_role r on r.user_id = ? where u.username like 'perfagent%'""", agent);
    }

    /** Bulk clone: borrowers, loan accounts, ledger and schedule (column lists read from the live schema). */
    private void clone(long baseLoan, int n) {
        long cust = jdbc.queryForObject("select customer_id from lms_loan_account where id = ?", Long.class, baseLoan);
        String cc = cols("cus_customer", "id", "cif_no", "pan_hash", "mobile_hash", "ckyc_no", "cbs_cif");
        jdbc.update("insert into cus_customer (cif_no, " + cc + ") select 'PERF' || lpad(g::text, 10, '0'), " + cc
                + " from cus_customer c, generate_series(1, ?) g where c.id = ?", n, cust);
        String lc = cols("lms_loan_account", "id", "loan_no", "application_id", "customer_id", "cbs_account_no", "umrn");
        jdbc.update("insert into lms_loan_account (loan_no, application_id, customer_id, " + lc + ") "
                + "select 'LN/PERF/' || lpad(g::text, 7, '0'), 900000000 + g, c.id, " + prefix(lc, "l")
                + " from lms_loan_account l cross join generate_series(1, ?) g"
                + " join cus_customer c on c.cif_no = 'PERF' || lpad(g::text, 10, '0') where l.id = ?", n, baseLoan);
        jdbc.execute("create temp table perf_map as select id as loan_id from lms_loan_account where loan_no like 'LN/PERF/%'");
        String ec = cols("lms_ledger_entry", "id", "loan_account_id", "reversal_of");
        jdbc.update("insert into lms_ledger_entry (loan_account_id, " + ec + ") select m.loan_id, " + prefix(ec, "e")
                + " from lms_ledger_entry e cross join perf_map m where e.loan_account_id = ?", baseLoan);
        String sc = cols("lms_repayment_schedule", "id", "loan_account_id");
        jdbc.update("insert into lms_repayment_schedule (loan_account_id, " + sc + ") select m.loan_id, " + prefix(sc, "s")
                + " from lms_repayment_schedule s cross join perf_map m where s.loan_account_id = ?", baseLoan);
        jdbc.execute("drop table perf_map");
    }

    private String cols(String table, String... exclude) {
        List<String> ex = List.of(exclude);
        return jdbc.queryForList("select column_name from information_schema.columns where table_name = ? and is_generated = 'NEVER'"
                + " and (identity_generation is null) order by ordinal_position", String.class, table).stream()
                .filter(c -> !ex.contains(c)).collect(Collectors.joining(", "));
    }

    private static String prefix(String cols, String alias) {
        return java.util.Arrays.stream(cols.split(", ")).map(c -> alias + "." + c).collect(Collectors.joining(", "));
    }
}
