package in.secureedge.lending.los.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.support.PostgresIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Document stage end to end: upload rules, antivirus, encryption at rest, maker-checker, completion. */
class LosDocumentApiIntegrationTest extends PostgresIntegrationTest {

    static final byte[] PDF = "%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
    static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0, 0, 13};
    static final String EICAR = "X5O!P%@AP[4\\PZX54(P^)7CC)7}$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test
    void fullDocumentStage() throws Exception {
        String maker = token("maker");
        String analyst = token("analyst");
        long id = createDraft(maker);
        long primary = body(mvc.perform(get("/api/v1/los/applications/" + id).header("Authorization", maker)))
                .at("/data/applicants/0/id").asLong();

        // checklist for PL_SALARIED primary = defaults + product rows
        JsonNode s = body(mvc.perform(get(docs(id)).header("Authorization", maker)).andExpect(status().isOk()));
        assertThat(items(s)).contains("PAN_CARD:true", "ADDRESS_PROOF:true", "BANK_STATEMENT:true", "PHOTO:false",
                "SALARY_SLIP:true", "FORM_16:false");

        // upload rules
        upload(maker, id, primary, "PAN_CARD", "pan.exe", "MZ-not-allowed".getBytes())
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("DOC-101"));
        upload(maker, id, primary, "PAN_CARD", "renamed.pdf", "just text, pretending".getBytes())
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("DOC-101"));
        upload(maker, id, primary, "PAN_CARD", "virus.pdf", EICAR.getBytes(StandardCharsets.US_ASCII))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("DOC-103"));
        upload(maker, id, primary, "NOT_A_TYPE", "x.pdf", PDF)
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("LDOC-102"));
        upload(maker, id, primary, "PAN_CARD", "../../etc/My PAN<card>.PDF", PDF).andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("select count(*) from aud_audit_log where action='UPLOAD_BLOCKED_INFECTED' "
                + "and new_value->>'ownerId' = ?", Long.class, String.valueOf(id))).isEqualTo(1L);

        s = body(mvc.perform(get(docs(id)).header("Authorization", maker)));
        JsonNode panDoc = doc(s, "PAN_CARD");
        assertThat(panDoc.get("fileName").asText()).isEqualTo("My PAN_card_.pdf");
        assertThat(state(s, "PAN_CARD")).isEqualTo("PENDING_REVIEW");
        assertThat(panDoc.get("reviewable").asBoolean()).as("draft: no review yet").isFalse();

        // stored encrypted: no file on disk contains the plaintext PDF header
        String key = jdbc.queryForObject("select storage_key from doc_document where id = ?", String.class,
                panDoc.get("id").asLong());
        Path stored = Path.of(System.getProperty("java.io.tmpdir"), "lending-test-docs", key);
        assertThat(new String(Files.readAllBytes(stored), StandardCharsets.ISO_8859_1)).doesNotContain("%PDF");

        // download: same bytes, attachment, no-store, audited
        byte[] downloaded = mvc.perform(get(docs(id) + "/" + panDoc.get("id").asLong() + "/download")
                        .header("Authorization", analyst))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"My PAN_card_.pdf\""))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(downloaded).isEqualTo(PDF);
        assertThat(jdbc.queryForObject("select count(*) from aud_audit_log where entity_type='DOC_DOCUMENT' "
                + "and entity_id=? and action='DOWNLOAD'", Long.class, panDoc.get("id").asLong())).isEqualTo(1L);

        // other documents, then take the application through KYC to DOCS_PENDING
        for (String t : new String[] {"ADDRESS_PROOF", "BANK_STATEMENT"}) {
            upload(maker, id, primary, t, t.toLowerCase() + ".pdf", PDF).andExpect(status().isCreated());
        }
        upload(maker, id, primary, "SALARY_SLIP", "slip.png", PNG).andExpect(status().isCreated());
        toDocsPending(maker, analyst, id, primary);

        // maker-checker: uploader cannot verify own upload
        long panId = doc(body(mvc.perform(get(docs(id)).header("Authorization", maker))), "PAN_CARD").get("id").asLong();
        review(maker, id, panId, "VERIFIED", null).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DOC-105"));
        review(analyst, id, panId, "REJECTED", null).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("LDOC-106"));

        // reject the salary slip, complete is refused, re-upload + verify, complete works
        long slipId = doc(body(mvc.perform(get(docs(id)).header("Authorization", maker))), "SALARY_SLIP").get("id").asLong();
        review(analyst, id, slipId, "REJECTED", "Slip is older than 3 months").andExpect(status().isOk());
        for (String t : new String[] {"PAN_CARD", "ADDRESS_PROOF", "BANK_STATEMENT"}) {
            long docId = doc(body(mvc.perform(get(docs(id)).header("Authorization", maker))), t).get("id").asLong();
            review(analyst, id, docId, "VERIFIED", "Matches original").andExpect(status().isOk());
        }
        mvc.perform(post(docs(id) + "/complete").header("Authorization", analyst))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("LDOC-105"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Salary slips")));
        upload(maker, id, primary, "SALARY_SLIP", "slip-new.pdf", PDF).andExpect(status().isCreated());
        s = body(mvc.perform(get(docs(id)).header("Authorization", analyst)));
        assertThat(state(s, "SALARY_SLIP")).isEqualTo("PENDING_REVIEW");
        long newSlip = doc(s, "SALARY_SLIP").get("id").asLong();
        review(analyst, id, newSlip, "VERIFIED", "Current month slip").andExpect(status().isOk());

        s = body(mvc.perform(post(docs(id) + "/complete").header("Authorization", analyst)).andExpect(status().isOk()));
        assertThat(s.at("/data/applicationStatus").asText()).isEqualTo("CREDIT_ASSESSMENT");
        assertThat(s.at("/data/actions/canUpload").asBoolean()).isFalse();
    }

    @Test
    void cannotReadAnotherApplicationsDocumentById() throws Exception {
        String maker = token("maker");
        long a = createDraft(maker);
        long b = createDraft(maker);
        long primaryA = body(mvc.perform(get("/api/v1/los/applications/" + a).header("Authorization", maker)))
                .at("/data/applicants/0/id").asLong();
        upload(maker, a, primaryA, "PHOTO", "p.png", PNG).andExpect(status().isCreated());
        long docId = doc(body(mvc.perform(get(docs(a)).header("Authorization", maker))), "PHOTO").get("id").asLong();
        mvc.perform(get(docs(b) + "/" + docId + "/download").header("Authorization", maker))
                .andExpect(status().isNotFound());
        mvc.perform(get(docs(a) + "/" + docId + "/download").header("Authorization", token("maker2")))
                .andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------ helpers

    private void toDocsPending(String maker, String analyst, long id, long primary) throws Exception {
        mvc.perform(post("/api/v1/los/applications/" + id + "/submit").header("Authorization", maker))
                .andExpect(status().isOk());
        for (int i = 0; i < 50; i++) { // wait for automatic PAN check
            JsonNode k = body(mvc.perform(get("/api/v1/los/applications/" + id + "/kyc").header("Authorization", maker)));
            if (k.toString().contains("\"checkType\":\"PAN\",\"required\":true,\"state\":\"PASSED\"")) {
                break;
            }
            Thread.sleep(100);
        }
        mvc.perform(post("/api/v1/los/applications/" + id + "/kyc/PENNY_DROP").header("Authorization", maker)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"applicantId\":" + primary + ",\"accountNumber\":\"50100012345678\",\"ifsc\":\"SBIN0001234\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/los/applications/" + id + "/kyc/complete").header("Authorization", analyst))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.applicationStatus").value("DOCS_PENDING"));
    }

    private ResultActions upload(String token, long id, long applicantId, String type, String name, byte[] content)
            throws Exception {
        return mvc.perform(multipart(docs(id)).file(new MockMultipartFile("file", name, "application/octet-stream", content))
                .param("applicantId", String.valueOf(applicantId)).param("docType", type).header("Authorization", token));
    }

    private ResultActions review(String token, long id, long docId, String decision, String remarks) throws Exception {
        return mvc.perform(post(docs(id) + "/" + docId + "/verify").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"decision\":\"" + decision + "\"" + (remarks == null ? "" : ",\"remarks\":\"" + remarks + "\"") + "}"));
    }

    private static Stream<JsonNode> primaryItems(JsonNode s) {
        return java.util.stream.StreamSupport.stream(s.at("/data/applicants/0/items").spliterator(), false);
    }

    private static java.util.List<String> items(JsonNode s) {
        return primaryItems(s).map(i -> i.get("docType").asText() + ":" + i.get("mandatory").asBoolean()).toList();
    }

    private static String state(JsonNode s, String type) {
        return primaryItems(s).filter(i -> type.equals(i.get("docType").asText())).findFirst().orElseThrow()
                .get("state").asText();
    }

    /** Newest document of the type. */
    private static JsonNode doc(JsonNode s, String type) {
        return primaryItems(s).filter(i -> type.equals(i.get("docType").asText())).findFirst().orElseThrow()
                .at("/documents/0");
    }

    private static String docs(long id) {
        return "/api/v1/los/applications/" + id + "/documents";
    }

    private long createDraft(String token) throws Exception {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        String pan = "D" + (char) ('A' + r.nextInt(26)) + (char) ('A' + r.nextInt(26)) + "QX"
                + String.format("%04d", 3000 + r.nextInt(5000)) + "Z";
        String body = """
                {"channel":"BRANCH","productCode":"PL_SALARIED","branchCode":"PAT001","requestedAmount":300000.00,
                 "tenureMonths":36,"purpose":"MEDICAL","primaryApplicant":{"name":"Neeraj Gupta","dob":"1987-07-07",
                 "pan":"%s","mobile":"9812345670","employmentType":"SALARIED","monthlyIncome":80000.00,
                 "address":{"line1":"12 Gandhi Maidan Road","pincode":"800001"}}}""".formatted(pan);
        return body(mvc.perform(post("/api/v1/los/applications").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isCreated()))
                .at("/data/applicationId").asLong();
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
