package in.secureedge.lending.los.documentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.los.predisbursal.api.event.ApplicationReadyForDisbursalEvent;
import in.secureedge.lending.platform.integration.client.esign.MockEsignAdapter;
import in.secureedge.lending.platform.integration.client.sms.MockSmsAdapter;
import in.secureedge.lending.support.LosJourney;
import in.secureedge.lending.support.LosJourney.NewApp;
import in.secureedge.lending.support.PostgresIntegrationTest;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;

/** LOS stages 7-8 end to end: sanction -> documents -> KFS OTP acceptance -> eSign -> mandate -> ready. */
@RecordApplicationEvents
class DocumentationToDisbursalReadyIntegrationTest extends PostgresIntegrationTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockSmsAdapter sms;
    @Autowired MockEsignAdapter esign;
    @Autowired ApplicationEvents events;

    @Test
    void sanctionToReadyForDisbursal() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        long id = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), LosJourney.pan("4321"));
        j.toCreditAssessment(id);
        j.completeCredit(id);
        j.submitUnderwriting(id, "300000", 36);
        String base = "/api/v1/los/applications/" + id;
        String bm = j.login("bm");
        String ops = j.login("ops");
        mvc.perform(post(base + "/decision").header("Authorization", bm).contentType(JSON).content("""
                {"action":"APPROVE","amount":300000,"roi":11.5,"tenure":36,
                 "conditions":[{"text":"Employer letter confirming employment","type":"PRE_DISBURSAL"}]}"""))
                .andExpect(jsonPath("$.data.result").value("SANCTIONED"));

        // documents are generated asynchronously after the sanction event
        JsonNode k = null;
        for (int i = 0; i < 80; i++) {
            k = j.body(mvc.perform(get(base + "/kfs").header("Authorization", j.maker)));
            if (k.at("/data/kfs/id").isNumber()) {
                break;
            }
            Thread.sleep(150);
        }
        assertThat(k.at("/data/kfs/apr").decimalValue()).isEqualByComparingTo("12.74");
        assertThat(k.at("/data/kfs/netDisbursed").decimalValue()).isEqualByComparingTo("294690.00");
        assertThat(k.at("/data/documents").size()).isEqualTo(5); // + DP note, schedule of charges (task 36)

        // the KFS PDF really shows the figures (text extracted with PDFBox)
        byte[] pdf = mvc.perform(get(base + "/documents/" + k.at("/data/kfs/kfsDocId").asLong() + "/download")
                .header("Authorization", j.maker)).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        String text;
        try (PDDocument doc = org.apache.pdfbox.Loader.loadPDF(pdf)) {
            text = new PDFTextStripper().getText(doc);
        }
        assertThat(text).contains("Key Fact Statement", "12.74%", "\u20B92,94,690.00", "\u20B93,00,000.00", "\u20B99,893.00")
                .contains("Grievance Redressal Officer");

        // eSign is not possible before KFS acceptance; OTP needs the KFS shown first
        mvc.perform(post(base + "/esign/initiate").header("Authorization", j.maker))
                .andExpect(jsonPath("$.code").value("DOCN-109"));
        mvc.perform(post(base + "/kfs/otp").header("Authorization", j.maker)).andExpect(jsonPath("$.code").value("DOCN-102"));
        mvc.perform(post(base + "/kfs/shown").header("Authorization", j.maker)).andExpect(status().isOk());
        mvc.perform(post(base + "/kfs/otp").header("Authorization", j.maker)).andExpect(status().isOk());
        Matcher m = Pattern.compile("is (\\d{6})").matcher(sms.lastMessage("9812340007"));
        assertThat(m.find()).isTrue();
        String otp = m.group(1);
        String wrong = otp.equals("000000") ? "111111" : "000000";
        mvc.perform(post(base + "/kfs/accept").header("Authorization", j.maker).header("User-Agent", "BranchTablet/1.0")
                .contentType(JSON).content("{\"otp\":\"" + wrong + "\"}")).andExpect(jsonPath("$.code").value("DOCN-106"));
        JsonNode accepted = j.body(mvc.perform(post(base + "/kfs/accept").header("Authorization", j.maker)
                .header("User-Agent", "BranchTablet/1.0").contentType(JSON).content("{\"otp\":\"" + otp + "\"}"))
                .andExpect(status().isOk()));
        assertThat(accepted.at("/data/applicationStatus").asText()).isEqualTo("DOCUMENTATION");
        assertThat(accepted.at("/data/kfs/acceptDevice").asText()).isEqualTo("BranchTablet/1.0");
        assertThat(accepted.at("/data/kfs/acceptIp").asText()).isNotBlank();
        assertThat(jdbc.queryForObject("select payload from ntf_notification where template_code='KFS_ACCEPT_OTP' "
                + "and reference_id like ? order by id desc limit 1", String.class, "%" + "/KFS")).contains("******")
                .doesNotContain(otp);

        // eSign: initiate, forged callback refused, signed callback moves to pre-disbursal, duplicate is harmless
        String txn = j.body(mvc.perform(post(base + "/esign/initiate").header("Authorization", j.maker)).andExpect(status().isOk()))
                .at("/data/transactionId").asText();
        String body = "{\"transactionId\":\"" + txn + "\",\"status\":\"SUCCESS\",\"signedPdfBase64\":\""
                + Base64.getEncoder().encodeToString(pdf) + "\"}";
        mvc.perform(post("/api/v1/los/esign/callback").contentType(JSON).content(body).header("X-Signature", "forged"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/los/esign/callback").contentType(JSON).content(body).header("X-Signature", esign.sign(body)))
                .andExpect(jsonPath("$.data.result").value("SIGNED"));
        mvc.perform(post("/api/v1/los/esign/callback").contentType(JSON).content(body).header("X-Signature", esign.sign(body)))
                .andExpect(jsonPath("$.data.result").value("SIGNED"));
        mvc.perform(get(base).header("Authorization", j.maker)).andExpect(jsonPath("$.data.status").value("PRE_DISBURSAL_CHECK"));

        // pre-disbursal: mandate missing + open condition -> not ready
        JsonNode pd = j.body(mvc.perform(get(base + "/pre-disbursal").header("Authorization", ops)));
        assertThat(pd.at("/data/ready").asBoolean()).isFalse();
        mvc.perform(post(base + "/ready-for-disbursal").header("Authorization", ops)).andExpect(jsonPath("$.code").value("PDC-101"));
        JsonNode md = j.body(mvc.perform(post(base + "/mandate").header("Authorization", j.maker).contentType(JSON)
                .content("{\"type\":\"ENACH\"}")).andExpect(status().isOk()));
        assertThat(md.at("/data/mandate/status").asText()).isEqualTo("ACTIVE");
        assertThat(md.at("/data/mandate/accountMasked").asText()).isEqualTo("XXXXXXXXXX5678");
        assertThat(md.at("/data/mandate/maxAmount").decimalValue()).isEqualByComparingTo("19786.00"); // 2 x EMI
        long cond = pd.at("/data/conditions/0/id").asLong();
        mvc.perform(post(base + "/conditions/" + cond + "/clear").header("Authorization", ops).contentType(JSON)
                .content("{\"remarks\":\"Employer letter on file, verified by phone\"}")).andExpect(status().isOk());
        pd = j.body(mvc.perform(get(base + "/pre-disbursal").header("Authorization", ops)));
        assertThat(pd.at("/data/ready").asBoolean()).isTrue();
        mvc.perform(post(base + "/ready-for-disbursal").header("Authorization", ops)).andExpect(status().isOk());
        mvc.perform(get(base).header("Authorization", j.maker)).andExpect(jsonPath("$.data.status").value("READY_FOR_DISBURSAL"));

        var ev = events.stream(ApplicationReadyForDisbursalEvent.class).filter(e -> e.applicationId() == id).findFirst().orElseThrow();
        assertThat(ev.amount()).isEqualByComparingTo("300000");
        assertThat(ev.umrn()).startsWith("NACH");
        assertThat(ev.toString()).as("no account number in the persisted event").doesNotContain("50100012345678");
        assertThat(j.body(mvc.perform(get("/api/v1/tasks/my").header("Authorization", ops))).toString())
                .contains("\"stage\":\"READY_FOR_DISBURSAL\"");
    }
}
