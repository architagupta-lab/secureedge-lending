package in.secureedge.lending.los.kyc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.support.PostgresIntegrationTest;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Task 41 on the mock adapters. Cheque OCR: markers in the image bytes (ACCT= / IFSC= / NAME=) set what is "read", the last four
 * digits of the account pick the outcome. FRMS: the last four digits of the mobile (6666 hard hit, 7777 alert, 8888 outage).
 */
class ChequeOcrFrmsIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test
    void chequeOcrReadsTheChequeAndKeepsOnlyWhatIsNeeded() throws Exception {
        String maker = token("maker");
        long id = createAndSubmit(maker, "9812345678");
        long applicant = primaryApplicantId(maker, id);

        // a good cheque: holder name matches -> PASSED, account (encrypted) and IFSC kept, the image is not
        JsonNode s = upload(id, maker, applicant, jpeg("ACCT=50100099995678 IFSC=sbin0001234 NAME=Asha Verma;"));
        JsonNode c = check(s, "CHEQUE_OCR");
        assertThat(c.get("state").asText()).isEqualTo("PASSED");
        assertThat(c.at("/latest/accountMasked").asText()).isEqualTo("XXXXXXXXXX5678");
        assertThat(c.at("/latest/ifsc").asText()).isEqualTo("SBIN0001234");
        assertThat(jdbc.queryForObject("select account_number from los_kyc_verification where id = ?", String.class,
                c.at("/latest/verificationId").asLong())).isNotEqualTo("50100099995678").isNotBlank();
        assertThat(jdbc.queryForObject("select count(*) from int_api_log where request::text like '%50100099995678%' "
                + "or response::text like '%50100099995678%'", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from int_api_log where endpoint = '/execute/document-ocr/cheque' and reference_id like ?",
                Long.class, "%/" + applicant + "/CHEQUE_OCR")).isEqualTo(1L);

        // partial name -> REVIEW; different person -> FAILED (overridable); not readable -> FAILED (not overridable); outage -> REVIEW
        assertThat(state(upload(id, maker, applicant, jpeg("ACCT=50100099991111 IFSC=SBIN0001234")), "CHEQUE_OCR")).isEqualTo("REVIEW");
        JsonNode mismatch = check(upload(id, maker, applicant, jpeg("ACCT=50100099992222 IFSC=SBIN0001234")), "CHEQUE_OCR");
        assertThat(mismatch.get("state").asText()).isEqualTo("FAILED");
        assertThat(mismatch.at("/latest/overridable").asBoolean()).isTrue();
        JsonNode unreadable = check(upload(id, maker, applicant, jpeg("ACCT=50100099990000 IFSC=SBIN0001234")), "CHEQUE_OCR");
        assertThat(unreadable.get("state").asText()).isEqualTo("FAILED");
        assertThat(unreadable.at("/latest/overridable").asBoolean()).isFalse();
        assertThat(state(upload(id, maker, applicant, jpeg("ACCT=50100099999999 IFSC=SBIN0001234")), "CHEQUE_OCR")).isEqualTo("REVIEW");

        // a read without a usable IFSC is never a pass: the officer enters the bank details by hand (REVIEW)
        JsonNode noIfsc = check(upload(id, maker, applicant, jpeg("ACCT=50100099995678 IFSC=BAD")), "CHEQUE_OCR");
        assertThat(noIfsc.get("state").asText()).isEqualTo("REVIEW");
        assertThat(noIfsc.at("/latest/message").asText()).contains("could not be read completely");

        // guards: not an image, empty, and the generic endpoint is not the way in
        send(id, maker, applicant, new MockMultipartFile("file", "x.txt", "text/plain", "hello world".getBytes(StandardCharsets.UTF_8)))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("KYC-118"));
        send(id, maker, applicant, new MockMultipartFile("file", "x.jpg", "image/jpeg", new byte[0]))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("KYC-118"));
        // a PDF is refused before the (billed) vendor call: Verify Edge reads photos only
        send(id, maker, applicant, new MockMultipartFile("file", "c.pdf", "application/pdf",
                "%PDF-1.7 ACCT=50100099995678".getBytes(StandardCharsets.ISO_8859_1)))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("KYC-118"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("not a PDF")));
        // WEBP is accepted
        assertThat(state(upload(id, maker, applicant, webp("ACCT=50100099995678 IFSC=SBIN0001234")), "CHEQUE_OCR"))
                .isEqualTo("PASSED");
        mvc.perform(post(kyc(id) + "/CHEQUE_OCR").header("Authorization", maker).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"applicantId\":" + applicant + "}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("KYC-117"));
        mvc.perform(multipart(kyc(id) + "/cheque-ocr").file(new MockMultipartFile("file", "c.jpg", "image/jpeg", jpeg("ACCT=1")))
                        .param("applicantId", String.valueOf(applicant)).header("Authorization", token("bcagent")))
                .andExpect(status().isNotFound());
    }

    @Test
    void frmsScreeningIsAutomaticAndAHitHoldsKyc() throws Exception {
        String maker = token("maker");
        String analyst = token("analyst");

        // clear: screened right after submission, passes
        long clear = createAndSubmit(maker, "9812345678");
        JsonNode s = awaitCheckState(maker, clear, "FRMS", "PASSED");
        assertThat(check(s, "FRMS").at("/latest/vendorRef").asText()).startsWith("FRMS-");
        assertThat(check(s, "FRMS").get("required").asBoolean()).isFalse();

        // alert -> REVIEW, an officer (not the maker) decides
        long alert = createAndSubmit(maker, "9812347777");
        s = awaitCheckState(maker, alert, "FRMS", "REVIEW");
        assertThat(check(s, "FRMS").at("/latest/message").asText()).contains("Risk score 65");
        long vid = check(s, "FRMS").at("/latest/verificationId").asLong();
        assertThat(check(s, "FRMS").at("/latest/overridable").asBoolean()).isTrue();
        mvc.perform(post(kyc(alert) + "/verifications/" + vid + "/decision").header("Authorization", maker)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"ACCEPTED\",\"remarks\":\"checked\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("KYC-104"));
        s = body(mvc.perform(post(kyc(alert) + "/verifications/" + vid + "/decision").header("Authorization", analyst)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"ACCEPTED\",\"remarks\":\"Same name, different person\"}"))
                .andExpect(status().isOk()));
        assertThat(check(s, "FRMS").get("state").asText()).isEqualTo("PASSED");

        // hard hit -> FAILED and cannot be overridden; KYC cannot complete even though every required check passed
        long block = createAndSubmit(maker, "9812346666");
        s = awaitCheckState(maker, block, "FRMS", "FAILED");
        assertThat(check(s, "FRMS").at("/latest/overridable").asBoolean()).isFalse();
        long applicant = primaryApplicantId(maker, block);
        awaitCheckState(maker, block, "PAN", "PASSED");
        body(mvc.perform(post(kyc(block) + "/PENNY_DROP").header("Authorization", maker).contentType(MediaType.APPLICATION_JSON)
                .content("{\"applicantId\":" + applicant + ",\"accountNumber\":\"50100099995678\",\"ifsc\":\"SBIN0001234\"}"))
                .andExpect(status().isOk()));
        assertThat(check(body(mvc.perform(get(kyc(block)).header("Authorization", analyst))), "PENNY_DROP").get("state").asText())
                .isEqualTo("PASSED");
        mvc.perform(post(kyc(block) + "/verifications/" + check(s, "FRMS").at("/latest/verificationId").asLong() + "/decision")
                        .header("Authorization", analyst).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"ACCEPTED\",\"remarks\":\"trying to clear a hit\"}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("KYC-103"));
        mvc.perform(post(kyc(block) + "/complete").header("Authorization", analyst))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("KYC-105"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("FRMS")));

        // outage with the default fail-closed setting -> REVIEW (nobody is cleared unscreened)
        long down = createAndSubmit(maker, "9812348888");
        assertThat(check(awaitCheckState(maker, down, "FRMS", "REVIEW"), "FRMS").at("/latest/providerStatus").asText()).isEqualTo("ERROR");

        // the PAN and mobile are not in the API log
        assertThat(jdbc.queryForObject("select count(*) from int_api_log where endpoint = 'frms/screen' and (request::text like '%9812346666%' "
                + "or request::text like '%ABCDE%')", Long.class)).isZero();
    }

    // ------------------------------------------------------------------ helpers

    private static String kyc(long id) {
        return "/api/v1/los/applications/" + id + "/kyc";
    }

    private static byte[] jpeg(String markers) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0});
        out.writeBytes(markers.getBytes(StandardCharsets.ISO_8859_1));
        return out.toByteArray();
    }

    private static byte[] webp(String markers) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes("RIFF".getBytes(StandardCharsets.ISO_8859_1));
        out.writeBytes(new byte[] {0, 0, 0, 0});
        out.writeBytes("WEBPVP8 ".getBytes(StandardCharsets.ISO_8859_1));
        out.writeBytes(markers.getBytes(StandardCharsets.ISO_8859_1));
        return out.toByteArray();
    }

    private ResultActions send(long id, String token, long applicant, MockMultipartFile file) throws Exception {
        return mvc.perform(multipart(kyc(id) + "/cheque-ocr").file(file).param("applicantId", String.valueOf(applicant))
                .header("Authorization", token));
    }

    private JsonNode upload(long id, String token, long applicant, byte[] content) throws Exception {
        return body(send(id, token, applicant, new MockMultipartFile("file", "cheque.jpg", "image/jpeg", content))
                .andExpect(status().isOk()));
    }

    private static String state(JsonNode summary, String type) {
        return check(summary, type).get("state").asText();
    }

    private JsonNode awaitCheckState(String token, long id, String type, String state) throws Exception {
        JsonNode s = null;
        for (int i = 0; i < 50; i++) {
            s = body(mvc.perform(get(kyc(id)).header("Authorization", token)).andExpect(status().isOk()));
            if (state.equals(check(s, type).get("state").asText())) {
                return s;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Check " + type + " never reached " + state + ": " + s);
    }

    private static JsonNode check(JsonNode summary, String type) {
        for (JsonNode c : summary.at("/data/applicants/0/checks")) {
            if (type.equals(c.get("checkType").asText())) {
                return c;
            }
        }
        throw new AssertionError("No check " + type);
    }

    private long primaryApplicantId(String token, long id) throws Exception {
        return body(mvc.perform(get("/api/v1/los/applications/" + id).header("Authorization", token)))
                .at("/data/applicants/0/id").asLong();
    }

    private long createAndSubmit(String token, String mobile) throws Exception {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        StringBuilder pan = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            pan.append((char) ('A' + r.nextInt(26)));
        }
        pan.append(String.format("%04d", r.nextInt(2, 9000))).append((char) ('A' + r.nextInt(26)));
        String req = """
                {"channel":"BRANCH","productCode":"PL_SALARIED","branchCode":"PAT001","requestedAmount":300000.00,
                 "tenureMonths":36,"purpose":"MEDICAL","primaryApplicant":{"name":"Asha Verma","dob":"1991-03-15",
                 "pan":"%s","mobile":"%s","employmentType":"SALARIED","monthlyIncome":65000.00,
                 "address":{"line1":"12 Gandhi Maidan Road","pincode":"800001"}}}""".formatted(pan, mobile);
        long id = body(mvc.perform(post("/api/v1/los/applications").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content(req))
                .andExpect(status().isCreated())).at("/data/applicationId").asLong();
        mvc.perform(post("/api/v1/los/applications/" + id + "/submit").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("KYC_PENDING"));
        return id;
    }

    private JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private String token(String user) throws Exception {
        String res = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + user + "\",\"password\":\"Secure@123\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return "Bearer " + json.readTree(res).at("/data/accessToken").asText();
    }
}
