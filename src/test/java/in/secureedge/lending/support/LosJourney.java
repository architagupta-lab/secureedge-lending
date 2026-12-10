package in.secureedge.lending.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Drives an application through the LOS stages over the real API (maker = "maker", checker =
 * "analyst"), so tests of a later stage can start from a realistic state. Extend with
 * {@code toUnderwriting}, {@code toSanctioned} ... as stages are built.
 */
public class LosJourney {

    static final byte[] PDF = "%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);

    private final MockMvc mvc;
    private final ObjectMapper json;
    public final String maker;
    public final String analyst;

    public LosJourney(MockMvc mvc, ObjectMapper json) throws Exception {
        this.mvc = mvc;
        this.json = json;
        this.maker = token("maker");
        this.analyst = token("analyst");
    }

    /** Application request; PAN digits drive the mock Verify Edge / bureau behaviour. */
    public record NewApp(String product, String amount, int tenure, String panDigits, String dob, String income) {
    }

    public static String pan(String digits) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            sb.append((char) ('A' + r.nextInt(26)));
        }
        return sb.append(digits).append((char) ('A' + r.nextInt(26))).toString();
    }

    public long create(NewApp a, String pan) throws Exception {
        String body = """
                {"channel":"BRANCH","productCode":"%s","branchCode":"PAT001","requestedAmount":%s,"tenureMonths":%d,
                 "purpose":"PERSONAL_OTHER","primaryApplicant":{"name":"Test Borrower","dob":"%s","pan":"%s",
                 "mobile":"9812340000","employmentType":"SALARIED","monthlyIncome":%s,
                 "address":{"line1":"12 Gandhi Maidan Road","pincode":"800001"}}}"""
                .formatted(a.product(), a.amount(), a.tenure(), a.dob(), pan, a.income());
        return body(mvc.perform(post("/api/v1/los/applications").header("Authorization", maker)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isCreated()))
                .at("/data/applicationId").asLong();
    }

    public long primaryApplicantId(long id) throws Exception {
        return body(mvc.perform(get("/api/v1/los/applications/" + id).header("Authorization", maker)))
                .at("/data/applicants/0/id").asLong();
    }

    /** DRAFT -> ... -> CREDIT_ASSESSMENT with every mandatory document uploaded and verified. */
    public void toCreditAssessment(long id) throws Exception {
        toCreditAssessmentAs(id, maker);
    }

    /** Same, with another maker (e.g. a user created in the test). */
    public void toCreditAssessmentAs(long id, String maker) throws Exception {
        long primary = body(mvc.perform(get("/api/v1/los/applications/" + id).header("Authorization", maker)))
                .at("/data/applicants/0/id").asLong();
        mvc.perform(post("/api/v1/los/applications/" + id + "/submit").header("Authorization", maker))
                .andExpect(status().isOk());
        for (int i = 0; i < 60; i++) {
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
                .andExpect(jsonPath("$.data.applicationStatus").value("DOCS_PENDING"));

        String docs = "/api/v1/los/applications/" + id + "/documents";
        for (JsonNode applicant : body(mvc.perform(get(docs).header("Authorization", maker))).at("/data/applicants")) {
            for (JsonNode item : applicant.get("items")) {
                if (item.get("mandatory").asBoolean()) {
                    mvc.perform(multipart(docs).file(new MockMultipartFile("file", "d.pdf", "application/pdf", PDF))
                            .param("applicantId", applicant.get("applicantId").asText())
                            .param("docType", item.get("docType").asText()).header("Authorization", maker))
                            .andExpect(status().isCreated());
                }
            }
        }
        for (JsonNode applicant : body(mvc.perform(get(docs).header("Authorization", analyst))).at("/data/applicants")) {
            for (JsonNode item : applicant.get("items")) {
                for (JsonNode d : item.get("documents")) {
                    mvc.perform(post(docs + "/" + d.get("id").asLong() + "/verify").header("Authorization", analyst)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"VERIFIED\"}"))
                            .andExpect(status().isOk());
                }
            }
        }
        mvc.perform(post(docs + "/complete").header("Authorization", analyst))
                .andExpect(jsonPath("$.data.applicationStatus").value("CREDIT_ASSESSMENT"));
    }

    /** CREDIT_ASSESSMENT -> consent, bureau pull, eligibility, complete. Returns the resulting status. */
    public String completeCredit(long id) throws Exception {
        long primary = primaryApplicantId(id);
        String base = "/api/v1/los/applications/" + id;
        mvc.perform(post(base + "/credit/consents").header("Authorization", maker).contentType(MediaType.APPLICATION_JSON)
                .content("{\"applicantId\":" + primary + ",\"mode\":\"OTP\"}")).andExpect(status().isOk());
        mvc.perform(post(base + "/bureau-pull").header("Authorization", analyst).contentType(MediaType.APPLICATION_JSON)
                .content("{\"applicantId\":" + primary + "}")).andExpect(status().isOk());
        mvc.perform(post(base + "/eligibility").header("Authorization", analyst)).andExpect(status().isOk());
        return body(mvc.perform(post(base + "/credit/complete").header("Authorization", analyst))
                .andExpect(status().isOk())).at("/data/status").asText();
    }

    /** UNDERWRITING -> policy check, justify every deviation, appraisal note, submit. Returns the new status. */
    public String submitUnderwriting(long id, String amount, int tenure) throws Exception {
        String base = "/api/v1/los/applications/" + id;
        JsonNode uw = body(mvc.perform(post(base + "/policy-check").header("Authorization", analyst)).andExpect(status().isOk()));
        for (JsonNode d : uw.at("/data/deviations")) {
            if ("PENDING".equals(d.get("status").asText())) {
                mvc.perform(post(base + "/deviations/" + d.get("id").asLong() + "/justification").header("Authorization", analyst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"justification\":\"Stable salaried employment of 9 years, salary credits verified\"}"))
                        .andExpect(status().isOk());
            }
        }
        mvc.perform(post(base + "/appraisal").header("Authorization", analyst).contentType(MediaType.APPLICATION_JSON)
                .content("{\"recommendation\":\"APPROVE\",\"recommendedAmount\":" + amount + ",\"recommendedTenure\":" + tenure
                        + ",\"notes\":\"Salaried applicant, verified income, repayment capacity adequate.\"}"))
                .andExpect(status().isOk());
        return body(mvc.perform(post(base + "/underwriting/submit").header("Authorization", analyst))
                .andExpect(status().isOk())).at("/data/status").asText();
    }

    /** SANCTIONED (after toCreditAssessment/completeCredit/submitUnderwriting) -> bm sanction -> ... -> READY_FOR_DISBURSAL. */
    /** SANCTIONED by bm, KFS generated, shown and accepted by OTP - the step just before eSign. */
    public void sanctionAndAcceptKfs(long id, in.secureedge.lending.platform.integration.client.sms.MockSmsAdapter sms)
            throws Exception {
        String base = "/api/v1/los/applications/" + id;
        String json = MediaType.APPLICATION_JSON_VALUE;
        mvc.perform(post(base + "/decision").header("Authorization", login("bm")).contentType(json)
                .content("{\"action\":\"APPROVE\",\"amount\":300000,\"roi\":11.5,\"tenure\":36}"))
                .andExpect(jsonPath("$.data.result").value("SANCTIONED"));
        for (int i = 0; i < 80; i++) {
            if (body(mvc.perform(get(base + "/kfs").header("Authorization", maker))).at("/data/kfs/id").isNumber()) {
                break;
            }
            Thread.sleep(150);
        }
        mvc.perform(post(base + "/kfs/shown").header("Authorization", maker));
        mvc.perform(post(base + "/kfs/otp").header("Authorization", maker));
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("is (\\d{6})").matcher(sms.lastMessage("9812340000"));
        if (!m.find()) {
            throw new IllegalStateException("no OTP");
        }
        mvc.perform(post(base + "/kfs/accept").header("Authorization", maker).contentType(json)
                .content("{\"otp\":\"" + m.group(1) + "\"}")).andExpect(status().isOk());
    }

    public void sanctionToReady(long id, in.secureedge.lending.platform.integration.client.sms.MockSmsAdapter sms,
            in.secureedge.lending.platform.integration.client.esign.MockEsignAdapter esign) throws Exception {
        sanctionAndAcceptKfs(id, sms);
        String base = "/api/v1/los/applications/" + id;
        String json = MediaType.APPLICATION_JSON_VALUE;
        String txn = body(mvc.perform(post(base + "/esign/initiate").header("Authorization", maker))).at("/data/transactionId").asText();
        String cb = "{\"transactionId\":\"" + txn + "\",\"status\":\"SUCCESS\",\"signedPdfBase64\":\""
                + java.util.Base64.getEncoder().encodeToString("%PDF-1.4\n%%EOF".getBytes()) + "\"}";
        mvc.perform(post("/api/v1/los/esign/callback").contentType(json).content(cb).header("X-Signature", esign.sign(cb)));
        mvc.perform(post(base + "/mandate").header("Authorization", maker).contentType(json).content("{\"type\":\"ENACH\"}"));
        mvc.perform(post(base + "/ready-for-disbursal").header("Authorization", login("ops"))).andExpect(status().isOk());
    }

    /** Waits for the loan account created from the handoff and returns its id. */
    public long loanFor(long appId) throws Exception {
        String ops = login("ops");
        for (int i = 0; i < 80; i++) {
            JsonNode r = body(mvc.perform(get("/api/v1/lms/loan-accounts?applicationId=" + appId).header("Authorization", ops)));
            if (r.at("/data/content").size() == 1) {
                return r.at("/data/content/0/id").asLong();
            }
            Thread.sleep(100);
        }
        throw new IllegalStateException("loan not created for application " + appId);
    }

    /** Creates an active user (admin API, temporary password changed) and returns its bearer token. */
    public String newUser(String role, String branchCode, long branchId) throws Exception {
        String admin = login("admin");
        String uname = (role.toLowerCase().replace('_', '-') + System.nanoTime() % 1000000);
        String json = MediaType.APPLICATION_JSON_VALUE;
        mvc.perform(post("/api/v1/admin/users").header("Authorization", admin).contentType(json).content("""
                {"username":"%s","fullName":"Test %s","branchId":%d,"roles":["%s"],"temporaryPassword":"Temp#Pass2026"}"""
                .formatted(uname, role, branchId, role))).andExpect(status().isCreated());
        String tmp = body(mvc.perform(post("/api/v1/auth/login").contentType(json)
                .content("{\"username\":\"" + uname + "\",\"password\":\"Temp#Pass2026\"}"))).at("/data/accessToken").asText();
        return "Bearer " + body(mvc.perform(post("/api/v1/auth/change-password").header("Authorization", "Bearer " + tmp)
                .contentType(json).content("{\"currentPassword\":\"Temp#Pass2026\",\"newPassword\":\"Second#User2026\"}")))
                .at("/data/accessToken").asText();
    }

    private final java.util.Map<String, String> tokens = new java.util.HashMap<>();

    public String login(String user) throws Exception {
        if (tokens.containsKey(user)) {
            return tokens.get(user);
        }
        tokens.put(user, token(user));
        return tokens.get(user);
    }

    public String loginFresh(String user) throws Exception {
        return token(user);
    }

    public JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private String token(String user) throws Exception {
        String res = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + user + "\",\"password\":\"Secure@123\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return "Bearer " + json.readTree(res).at("/data/accessToken").asText();
    }
}
