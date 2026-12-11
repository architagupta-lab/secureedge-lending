package in.secureedge.lending.lms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** Every Blueprint 13.2 report on a realistic portfolio (one current loan, one NPA), async files, customer PDFs. */
@TestPropertySource(properties = "secureedge.scheduling.enabled=false")
class ReportsIntegrationTest extends PostgresIntegrationTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockSmsAdapter sms;
    @Autowired MockEsignAdapter esign;
    @Autowired OutboxApi outbox;
    @Autowired EodApi eod;
    @Autowired BusinessDateService businessDate;
    @Autowired in.secureedge.lending.lms.reporting.service.CustomerDocumentService customerDocs;
    @Autowired in.secureedge.lending.platform.document.api.DocumentApi documents;

    private LosJourney j;
    private String ops;
    private int seq;

    @Test
    void blueprintReports() throws Exception {
        j = new LosJourney(mvc, json);
        ops = j.login("ops");
        String accounts = j.login("accounts");
        String auditor = j.login("auditor");
        LocalDate start = businessDate.today();
        long a = disbursed(LosJourney.pan("4321"), "RPA");
        long b = disbursed(LosJourney.pan("4321"), "RPB");
        String noA = loan(a).at("/data/loan/loanNo").asText();
        String noB = loan(b).at("/data/loan/loanNo").asText();
        // B unpaid to NPA (A paid on time), then on to the next month-end (provision + CIC file)
        while (!"NPA".equals(loan(b).at("/data/loan/status").asText())) {
            runEod();
            payAll(a);
        }
        LocalDate npaDay = businessDate.today();
        while (businessDate.today().getMonthValue() == npaDay.getMonthValue()) {
            runEod();
            payAll(a);
        }
        String range = "{\"from\":\"" + start + "\",\"to\":\"" + businessDate.today() + "\"}";

        JsonNode r = preview("APPLICATION_PIPELINE", "{}", accounts);
        assertThat(r.at("/data/headers/0").asText()).isEqualTo("status");
        assertThat(r.at("/data/rows").toString()).contains("DISBURSED");

        // sanctions carry real timestamps: the register filters on IST calendar dates, whatever the business date
        java.time.LocalDate wallToday = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
        String wallRange = "{\"from\":\"" + wallToday.minusDays(1) + "\",\"to\":\"" + wallToday + "\"}";
        r = preview("SANCTION_REGISTER", wallRange, accounts);
        assertThat(r.at("/data/summary/sanctions").asLong()).isGreaterThanOrEqualTo(2);

        r = preview("DEVIATION_REPORT", wallRange, accounts);
        assertThat(r.at("/data/headers").toString()).contains("rule_code");

        r = preview("DISBURSAL_REGISTER", range, accounts);
        assertThat(r.at("/data/rows").toString()).contains(noA).contains(noB).contains("294690");

        r = preview("DCB", range, accounts);
        BigDecimal demand = jdbc.queryForObject("""
                select sum(i.principal_due + i.interest_due) from lms_installment_due i join lms_loan_account l on l.id = i.loan_account_id
                where i.due_date between ? and ?""", BigDecimal.class, start, businessDate.today());
        assertThat(r.at("/data/summary/demand").decimalValue()).isEqualByComparingTo(demand);
        assertThat(r.at("/data/summary/collected").decimalValue()).isPositive().isLessThan(demand);

        r = preview("DPD_SMA", "{}", accounts);
        assertThat(r.at("/data/rows").toString()).contains(noB).doesNotContain(noA);

        r = preview("NPA_MOVEMENT", range, accounts);
        assertThat(r.at("/data/rows/1/0").asText()).isEqualTo("Additions");
        assertThat(r.at("/data/rows/1/1").asLong()).isGreaterThanOrEqualTo(1);
        assertThat(r.at("/data/rows/5/2").decimalValue()).as("closing NPA includes loan B")
                .isGreaterThanOrEqualTo(loan(b).at("/data/balances/principalOutstanding").decimalValue());

        r = preview("PROVISIONING", "{}", accounts);
        assertThat(r.at("/data/rows").toString()).contains("SUB_STANDARD");
        assertThat(r.at("/data/summary/totalProvision").decimalValue()).isPositive();

        r = preview("PORTFOLIO", "{}", accounts);
        BigDecimal snap = jdbc.queryForObject("""
                select sum(principal_outstanding) from rpt_loan_snapshot where business_date = (select max(business_date) from rpt_loan_snapshot)
                and status not in ('CLOSED','WRITTEN_OFF')""", BigDecimal.class);
        assertThat(r.at("/data/summary/totalPrincipal").decimalValue()).isEqualByComparingTo(snap);

        r = preview("NACH", range, accounts);
        assertThat(r.at("/data/headers").toString()).contains("bounce_rate_pct");

        r = preview("COLLECTION_AGENT", "{}", accounts);
        assertThat(r.at("/data/headers").toString()).contains("ptp_kept");

        // regulatory: CIC file carries full identity (restricted); CRILC threshold 5 Cr -> no retail rows
        mvc.perform(post("/api/v1/reports/CIC_FILE/preview").header("Authorization", ops).contentType(JSON).content("{}"))
                .andExpect(status().isForbidden());
        r = preview("CIC_FILE", "{}", accounts);
        assertThat(r.at("/data/rows").toString()).contains(noB).contains("SUB_STANDARD").containsPattern("[A-Z]{5}4321[A-Z]");
        assertThat(preview("CRILC_SMA", "{}", accounts).at("/data/rows").size()).isZero();
        mvc.perform(post("/api/v1/reports/AUDIT_ACTIVITY/preview").header("Authorization", accounts).contentType(JSON).content("{}"))
                .andExpect(status().isForbidden());
        assertThat(preview("AUDIT_ACTIVITY", "{}", auditor).at("/data/rows").size()).as("audit uses wall-clock dates").isPositive();

        // month-end CIC file produced by EOD; visible to REPORT:REGULATORY only
        assertThat(j.body(mvc.perform(get("/api/v1/reports/requests").header("Authorization", accounts))).at("/data").toString())
                .contains("CIC_FILE");
        assertThat(j.body(mvc.perform(get("/api/v1/reports/requests").header("Authorization", ops))).at("/data").toString())
                .doesNotContain("CIC_FILE");

        // async file: request -> READY -> CSV download (audited; other users cannot fetch it)
        long rid = j.body(mvc.perform(post("/api/v1/reports/DISBURSAL_REGISTER/requests").header("Authorization", accounts)
                .contentType(JSON).content(range))).at("/data/requestId").asLong();
        for (int i = 0; i < 50 && !"READY".equals(jdbc.queryForObject("select status from rpt_report_request where id = ?", String.class, rid)); i++) {
            Thread.sleep(100);
        }
        byte[] csv = mvc.perform(get("/api/v1/reports/requests/" + rid + "/download").header("Authorization", accounts))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(csv, StandardCharsets.UTF_8)).startsWith("﻿value_date,loan_no").contains(noA);
        mvc.perform(get("/api/v1/reports/requests/" + rid + "/download").header("Authorization", ops)).andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("select count(*) from aud_audit_log where action = 'DOWNLOAD_DISBURSAL_REGISTER' and entity_id = ?",
                Long.class, rid)).isEqualTo(1L);

        // year-end batch (N6): one stored certificate per loan and year, a second run adds nothing
        int certFy = businessDate.today().getMonthValue() >= 4 ? businessDate.today().getYear() + 1 : businessDate.today().getYear();
        boolean paidInterest = jdbc.queryForObject("select count(*) from lms_ledger_entry where loan_account_id = ? and dr_cr = 'CR' "
                + "and component = 'INTEREST' and amount > 0 and txn_type in ('RECEIPT','PREPAYMENT') and value_date between ? and ?",
                Long.class, a, LocalDate.of(certFy - 1, 4, 1), LocalDate.of(certFy, 3, 31)) > 0;
        assertThat(customerDocs.loansWithInterestPaid(certFy).contains(a)).isEqualTo(paidInterest);
        assertThat(customerDocs.issueInterestCertificate(a, certFy)).isTrue();
        assertThat(customerDocs.issueInterestCertificate(a, certFy)).isFalse();
        assertThat(documents.list("LMS_LOAN", a).stream().filter(d -> "INTEREST_CERTIFICATE".equals(d.docType())).count()).isEqualTo(1L);

        // customer documents
        assertThat(pdfText("/api/v1/lms/loan-accounts/" + a + "/documents/SOA"))
                .contains("Statement of account", noA, "DISBURSAL", "RECEIPT");
        int fy = businessDate.today().getMonthValue() >= 4 ? businessDate.today().getYear() + 1 : businessDate.today().getYear();
        assertThat(pdfText("/api/v1/lms/loan-accounts/" + a + "/documents/INTEREST_CERTIFICATE?fy=" + fy))
                .contains("Interest certificate", noA, "Principal", "Interest").containsPattern("₹[0-9,]+\\.[0-9]{2}");
    }

    private JsonNode preview(String code, String body, String token) throws Exception {
        return j.body(mvc.perform(post("/api/v1/reports/" + code + "/preview").header("Authorization", token).contentType(JSON)
                .content(body)).andExpect(status().isOk()));
    }

    private String pdfText(String url) throws Exception {
        byte[] pdf = mvc.perform(get(url).header("Authorization", ops)).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (PDDocument d = org.apache.pdfbox.Loader.loadPDF(pdf)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true); // visual reading order (bold runs are separate content-stream chunks)
            return stripper.getText(d);
        }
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

    private void payAll(long loanId) throws Exception {
        JsonNode l = loan(loanId);
        BigDecimal due = l.at("/data/balances/chargesDue").decimalValue();
        for (JsonNode d : l.at("/data/openDues")) {
            due = due.add(d.get("interestOutstanding").decimalValue()).add(d.get("principalOutstanding").decimalValue());
        }
        if (due.signum() > 0) {
            mvc.perform(post("/api/v1/lms/loan-accounts/" + loanId + "/receipts").header("Authorization", ops)
                    .header("Idempotency-Key", "RPP-" + loanId + "-" + (++seq)).contentType(JSON)
                    .content("{\"amount\":" + due + ",\"mode\":\"CASH\"}")).andExpect(status().isCreated());
        }
    }

    private JsonNode loan(long id) throws Exception {
        return j.body(mvc.perform(get("/api/v1/lms/loan-accounts/" + id).header("Authorization", ops)));
    }
}
