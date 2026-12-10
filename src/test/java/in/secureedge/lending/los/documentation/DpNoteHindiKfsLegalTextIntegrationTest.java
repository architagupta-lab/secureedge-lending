package in.secureedge.lending.los.documentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.integration.client.esign.MockEsignAdapter;
import in.secureedge.lending.platform.integration.client.sms.MockSmsAdapter;
import in.secureedge.lending.support.LosJourney;
import in.secureedge.lending.support.LosJourney.NewApp;
import in.secureedge.lending.support.PostgresIntegrationTest;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Task 36: DP note + schedule of charges generated with the KFS and signed in one eSign pack, the customer's language
 * (Hindi KFS beside the English master, Hindi OTP SMS), and the bank's legal clauses under config maker-checker.
 */
class DpNoteHindiKfsLegalTextIntegrationTest extends PostgresIntegrationTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockSmsAdapter sms;
    @Autowired MockEsignAdapter esign;

    private LosJourney j;

    private long sanctionReadyApp() throws Exception {
        j = new LosJourney(mvc, json);
        long id = j.create(new NewApp("PL_SALARIED", "300000", 36, "3636", "1988-08-08", "80000"), LosJourney.pan("3636"));
        j.toCreditAssessment(id);
        j.completeCredit(id);
        j.submitUnderwriting(id, "300000", 36);
        return id;
    }

    private JsonNode waitForKfs(String base, long notId) throws Exception {
        for (int i = 0; i < 80; i++) {
            JsonNode k = j.body(mvc.perform(get(base + "/kfs").header("Authorization", j.maker)));
            if (k.at("/data/kfs/id").isNumber() && k.at("/data/kfs/id").asLong() != notId) {
                return k.at("/data");
            }
            Thread.sleep(150);
        }
        throw new AssertionError("KFS not generated");
    }

    private byte[] download(String base, long docId) throws Exception {
        return mvc.perform(get(base + "/documents/" + docId + "/download").header("Authorization", j.maker))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
    }

    private static String text(byte[] pdf) throws Exception {
        try (PDDocument d = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(d);
        }
    }

    private static int pages(byte[] pdf) throws Exception {
        try (PDDocument d = Loader.loadPDF(pdf)) {
            return d.getNumberOfPages();
        }
    }

    private String setLanguage(String base, String body) throws Exception {
        return mvc.perform(put(base + "/language").header("Authorization", j.maker).contentType(JSON).content(body))
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void hindiKfsDpNoteScheduleOfChargesAndEsignPack() throws Exception {
        long id = sanctionReadyApp();
        String base = "/api/v1/los/applications/" + id;

        // language: English until set; only en / hi; set to Hindi before sanction
        mvc.perform(get(base + "/language").header("Authorization", j.maker))
                .andExpect(jsonPath("$.data.language").value("en")).andExpect(jsonPath("$.data.explicit").value(false));
        assertThat(setLanguage(base, "{\"language\":\"ta\"}")).contains("COMMON-400");
        mvc.perform(put(base + "/language").header("Authorization", j.login("auditor")).contentType(JSON)
                .content("{\"language\":\"hi\"}")).andExpect(status().isForbidden());
        assertThat(setLanguage(base, "{\"language\":\"hi\",\"remarks\":\"Customer reads Hindi\"}"))
                .contains("\"language\":\"hi\"", "\"regenerated\":false");

        mvc.perform(post(base + "/decision").header("Authorization", j.login("bm")).contentType(JSON)
                .content("{\"action\":\"APPROVE\",\"amount\":300000,\"roi\":11.5,\"tenure\":36}"))
                .andExpect(jsonPath("$.data.result").value("SANCTIONED"));
        JsonNode d = waitForKfs(base, -1);
        JsonNode kfs = d.at("/kfs");
        assertThat(kfs.at("/language").asText()).isEqualTo("hi");
        assertThat(d.at("/documents").size()).isEqualTo(6);
        assertThat(d.at("/documents").toString()).contains("\"DP_NOTE\"", "\"SCHEDULE_OF_CHARGES\"", "\"KFS_LOCAL\"");

        // English KFS stays the searchable master; the Hindi KFS is a real multi-page PDF drawn as vector outlines
        assertThat(text(download(base, kfs.at("/kfsDocId").asLong()))).contains("Key Fact Statement", "12.74%");
        byte[] hindi = download(base, kfs.at("/kfsLocalDocId").asLong());
        assertThat(new String(hindi, 0, 5)).isEqualTo("%PDF-");
        assertThat(pages(hindi)).isGreaterThanOrEqualTo(1);
        assertThat(text(hindi).trim()).as("Devanagari is drawn as shapes, not extractable text").isEmpty();

        // DP note + schedule of charges carry the sanction figures; sample legal text is flagged as DRAFT
        String dp = text(download(base, kfs.at("/dpNoteDocId").asLong()));
        assertThat(dp).contains("DEMAND PROMISSORY NOTE", "₹3,00,000.00", "11.50%", "Promise to pay", "DRAFT");
        String charges = text(download(base, kfs.at("/chargesDocId").asLong()));
        assertThat(charges).contains("Schedule of charges", "PL_SALARIED");
        String agreement = text(download(base, kfs.at("/agreementDocId").asLong()));
        assertThat(agreement).contains("7. Events of default", "12. Governing law and jurisdiction", "DRAFT");

        // switching language while the KFS is not accepted regenerates the set in the new language
        assertThat(setLanguage(base, "{\"language\":\"en\"}")).contains("\"regenerated\":true");
        JsonNode en = waitForKfs(base, -1).at("/kfs");
        assertThat(en.at("/id").asLong()).isNotEqualTo(kfs.at("/id").asLong());
        assertThat(en.at("/language").asText()).isEqualTo("en");
        assertThat(en.at("/kfsLocalDocId").asLong(0)).isZero(); // no Hindi copy
        assertThat(setLanguage(base, "{\"language\":\"hi\"}")).contains("\"regenerated\":true");
        kfs = waitForKfs(base, -1).at("/kfs");
        assertThat(kfs.at("/language").asText()).isEqualTo("hi");

        // the KFS OTP goes out in Hindi (Hindi DLT template), OTP masked in the stored payload
        mvc.perform(post(base + "/kfs/shown").header("Authorization", j.maker)).andExpect(status().isOk());
        mvc.perform(post(base + "/kfs/otp").header("Authorization", j.maker)).andExpect(status().isOk());
        String msg = sms.lastMessage("9812340000");
        assertThat(msg).contains("मुख्य तथ्य विवरण");
        Matcher m = Pattern.compile("OTP (\\d{6})").matcher(msg);
        assertThat(m.find()).isTrue();
        assertThat(jdbc.queryForObject("select payload from ntf_notification where template_code = 'KFS_ACCEPT_OTP' "
                + "and reference_id like ? order by id desc limit 1", String.class, "%/KFS")).contains("******")
                .doesNotContain(m.group(1));
        mvc.perform(post(base + "/kfs/accept").header("Authorization", j.maker).contentType(JSON)
                .content("{\"otp\":\"" + m.group(1) + "\"}")).andExpect(status().isOk());

        // after acceptance the language is fixed
        assertThat(setLanguage(base, "{\"language\":\"en\"}")).contains("LANG-102");

        // one eSign covers agreement + DP note + schedule of charges
        String txn = j.body(mvc.perform(post(base + "/esign/initiate").header("Authorization", j.maker))
                .andExpect(status().isOk())).at("/data/transactionId").asText();
        long packId = jdbc.queryForObject("select document_id from los_esign where txn_id = ?", Long.class, txn);
        assertThat(jdbc.queryForObject("select doc_type from doc_document where id = ?", String.class, packId))
                .isEqualTo("ESIGN_PACK");
        byte[] pack = download(base, packId);
        int expected = pages(download(base, kfs.at("/agreementDocId").asLong()))
                + pages(download(base, kfs.at("/dpNoteDocId").asLong())) + pages(download(base, kfs.at("/chargesDocId").asLong()));
        assertThat(pages(pack)).isEqualTo(expected);
        assertThat(text(pack)).contains("Loan agreement", "DEMAND PROMISSORY NOTE", "Schedule of charges");

        // pre-disbursal: DP note pending before signing, passed after
        String ops = j.login("ops");
        String cb = "{\"transactionId\":\"" + txn + "\",\"status\":\"SUCCESS\",\"signedPdfBase64\":\""
                + Base64.getEncoder().encodeToString(pack) + "\"}";
        mvc.perform(post("/api/v1/los/esign/callback").contentType(JSON).content(cb).header("X-Signature", esign.sign(cb)))
                .andExpect(jsonPath("$.data.result").value("SIGNED"));
        JsonNode pd = j.body(mvc.perform(get(base + "/pre-disbursal").header("Authorization", ops)));
        assertThat(pd.at("/data/checks").toString()).contains("\"code\":\"DP_NOTE\"");
        for (JsonNode c : pd.at("/data/checks")) {
            if ("DP_NOTE".equals(c.path("code").asText())) {
                assertThat(c.path("passed").asBoolean()).isTrue();
            }
        }
    }

    @Test
    void legalClausesAreMakerChecked() throws Exception {
        j = new LosJourney(mvc, json);
        String admin = j.login("admin");
        long ho = jdbc.queryForObject("select id from mst_branch where code = 'HO001'", Long.class);
        String checker = j.newUser("ADMIN", "HO001", ho);
        String clauses = "/api/v1/admin/legal-clauses";
        // the database is shared between test classes / runs: start from the seeded clauses
        jdbc.update("delete from cfg_legal_clause where clause_no = 20");
        jdbc.update("update cfg_change_request set status = 'CANCELLED' where config_type = 'LEGAL_CLAUSE' and status = 'PENDING'");
        jdbc.update("update cfg_legal_clause set legal_ref = 'PLACEHOLDER', active = true where document_type = 'DP_NOTE' "
                + "or clause_no = 7");

        JsonNode all = j.body(mvc.perform(get(clauses).header("Authorization", admin)).andExpect(status().isOk()));
        assertThat(all.at("/data").size()).isGreaterThanOrEqualTo(8);
        mvc.perform(get(clauses + "?documentType=DP_NOTE").header("Authorization", j.login("auditor")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].documentType").value("DP_NOTE"));
        mvc.perform(get(clauses).header("Authorization", j.maker)).andExpect(status().isForbidden());

        String body = """
                {"title":"Events of default","body":"Any of these is an event of default: an instalment unpaid for 90 days, a false statement, insolvency.",
                 "legalRef":"%s","reason":"Legal team approved wording"}""";
        // rules: approval reference required, agreement clauses start at 7, English only
        mvc.perform(put(clauses + "/LOAN_AGREEMENT/en/7").header("Authorization", admin).contentType(JSON)
                .content(body.formatted("PLACEHOLDER"))).andExpect(jsonPath("$.code").value("LGL-105"));
        mvc.perform(put(clauses + "/LOAN_AGREEMENT/en/3").header("Authorization", admin).contentType(JSON)
                .content(body.formatted("LEGAL/2026/14"))).andExpect(jsonPath("$.code").value("LGL-103"));
        mvc.perform(put(clauses + "/LOAN_AGREEMENT/hi/7").header("Authorization", admin).contentType(JSON)
                .content(body.formatted("LEGAL/2026/14"))).andExpect(jsonPath("$.code").value("LGL-102"));
        mvc.perform(put(clauses + "/OFFER_LETTER/en/7").header("Authorization", admin).contentType(JSON)
                .content(body.formatted("LEGAL/2026/14"))).andExpect(jsonPath("$.code").value("LGL-101"));

        // maker requests, maker cannot approve, a second admin approves -> applied
        long changeId = j.body(mvc.perform(put(clauses + "/LOAN_AGREEMENT/en/7").header("Authorization", admin)
                .contentType(JSON).content(body.formatted("LEGAL/2026/14"))).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.status").value("PENDING"))).at("/data/id").asLong();
        mvc.perform(get(clauses + "/LOAN_AGREEMENT/en/7").header("Authorization", admin))
                .andExpect(jsonPath("$.data.legalRef").value("PLACEHOLDER"));
        mvc.perform(post("/api/v1/admin/config-changes/" + changeId + "/approve").header("Authorization", admin)
                .contentType(JSON).content("{}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/config-changes/" + changeId + "/approve").header("Authorization", checker)
                .contentType(JSON).content("{}")).andExpect(status().isOk());
        mvc.perform(get(clauses + "/LOAN_AGREEMENT/en/7").header("Authorization", admin))
                .andExpect(jsonPath("$.data.legalRef").value("LEGAL/2026/14"))
                .andExpect(jsonPath("$.data.body").value(org.hamcrest.Matchers.startsWith("Any of these")));

        // a new clause, then withdrawn
        long add = j.body(mvc.perform(put(clauses + "/LOAN_AGREEMENT/en/20").header("Authorization", admin)
                .contentType(JSON).content(body.formatted("LEGAL/2026/15").replace("Events of default", "Insurance")))
                .andExpect(status().isAccepted())).at("/data/id").asLong();
        mvc.perform(post("/api/v1/admin/config-changes/" + add + "/approve").header("Authorization", checker)
                .contentType(JSON).content("{}")).andExpect(status().isOk());
        long wd = j.body(mvc.perform(delete(clauses + "/LOAN_AGREEMENT/en/20?reason=Not offered").header("Authorization", admin))
                .andExpect(status().isAccepted())).at("/data/id").asLong();
        mvc.perform(post("/api/v1/admin/config-changes/" + wd + "/approve").header("Authorization", checker)
                .contentType(JSON).content("{}")).andExpect(status().isOk());
        mvc.perform(get(clauses + "/LOAN_AGREEMENT/en/20").header("Authorization", admin))
                .andExpect(jsonPath("$.data.active").value(false));

        // the DP note keeps at least its promise to pay
        long dp2 = j.body(mvc.perform(delete(clauses + "/DP_NOTE/en/2?reason=Simplify the note").header("Authorization", admin))
                .andExpect(status().isAccepted())).at("/data/id").asLong();
        mvc.perform(post("/api/v1/admin/config-changes/" + dp2 + "/approve").header("Authorization", checker)
                .contentType(JSON).content("{}")).andExpect(status().isOk());
        mvc.perform(delete(clauses + "/DP_NOTE/en/1?reason=Remove all").header("Authorization", admin))
                .andExpect(jsonPath("$.code").value("LGL-107"));
        mvc.perform(get(clauses + "/DP_NOTE/en/9").header("Authorization", admin)).andExpect(status().isNotFound());

        // the approved wording appears in agreements generated afterwards, without the PLACEHOLDER label for that clause
        long id = sanctionReadyApp();
        String base = "/api/v1/los/applications/" + id;
        mvc.perform(post(base + "/decision").header("Authorization", j.login("bm")).contentType(JSON)
                .content("{\"action\":\"APPROVE\",\"amount\":300000,\"roi\":11.5,\"tenure\":36}"))
                .andExpect(jsonPath("$.data.result").value("SANCTIONED"));
        JsonNode k = waitForKfs(base, -1).at("/kfs");
        String agreement = text(download(base, k.at("/agreementDocId").asLong()));
        assertThat(agreement).contains("an instalment unpaid for 90 days", "Legal ref: LEGAL/2026/14").doesNotContain("Insurance");
        assertThat(text(download(base, k.at("/dpNoteDocId").asLong()))).doesNotContain("Waiver of presentment");

        // restore seed state for other tests sharing the database
        jdbc.update("update cfg_legal_clause set active = true where document_type = 'DP_NOTE'");
    }
}
