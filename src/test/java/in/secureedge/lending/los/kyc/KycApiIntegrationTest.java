package in.secureedge.lending.los.kyc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.los.application.api.event.ApplicationRejectedEvent;
import in.secureedge.lending.support.PostgresIntegrationTest;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;

/**
 * KYC journey on PostgreSQL with the mock Verify Edge adapter. Mock behaviour is driven by the last
 * four digits (see MockVerifyEdgeAdapter): 1111 partial name, 0000 not found, 9999 outage.
 */
@RecordApplicationEvents
class KycApiIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired ApplicationEvents events;

    @Test
    void happyPathWithPartialPennyDropReviewedByChecker() throws Exception {
        String maker = token("maker");
        String analyst = token("analyst");
        long id = createAndSubmit(maker, panWithDigits("5678"));
        long primary = primaryApplicantId(maker, id);

        // automatic PAN check after submit (async listener)
        JsonNode s = awaitCheckState(maker, id, "PAN", "PASSED");
        JsonNode runBy = check(s, "PAN").at("/latest/runBy");
        assertThat(runBy.isMissingNode() || runBy.isNull()).as("run by system (null fields are omitted from JSON)").isTrue();
        assertThat(s.at("/data/actions/canComplete").asBoolean()).as("penny drop still missing").isFalse();

        // penny drop: account ending 1111 -> name returned with initial -> REVIEW
        s = body(mvc.perform(post(kyc(id) + "/PENNY_DROP").header("Authorization", maker)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"applicantId\":" + primary + ",\"accountNumber\":\"50100099991111\",\"ifsc\":\"SBIN0001234\"}"))
                .andExpect(status().isOk()));
        JsonNode pd = check(s, "PENNY_DROP");
        assertThat(pd.get("state").asText()).isEqualTo("REVIEW");
        assertThat(pd.at("/latest/matchScore").asInt()).isBetween(70, 89);
        assertThat(pd.at("/latest/accountMasked").asText()).isEqualTo("XXXXXXXXXX1111");
        long vid = pd.at("/latest/verificationId").asLong();

        // maker cannot override own application's KYC (maker-checker)
        mvc.perform(post(kyc(id) + "/verifications/" + vid + "/decision").header("Authorization", maker)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"ACCEPTED\",\"remarks\":\"bank letter seen\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("KYC-104"));

        // complete is refused while a required check is not passed
        mvc.perform(post(kyc(id) + "/complete").header("Authorization", analyst))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("KYC-105"));

        // checker accepts with remarks
        s = body(mvc.perform(post(kyc(id) + "/verifications/" + vid + "/decision").header("Authorization", analyst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"ACCEPTED\",\"remarks\":\"Cancelled cheque matches full name\"}"))
                .andExpect(status().isOk()));
        assertThat(check(s, "PENNY_DROP").get("state").asText()).isEqualTo("PASSED");
        assertThat(check(s, "PENNY_DROP").at("/latest/decidedByName").asText()).isEqualTo("Amit Credit Analyst");

        // complete -> DOCS_PENDING
        s = body(mvc.perform(post(kyc(id) + "/complete").header("Authorization", analyst)).andExpect(status().isOk()));
        assertThat(s.at("/data/applicationStatus").asText()).isEqualTo("DOCS_PENDING");
        mvc.perform(get("/api/v1/los/applications/" + id).header("Authorization", maker))
                .andExpect(jsonPath("$.data.history[3].toStatus").value("KYC_VERIFIED"))
                .andExpect(jsonPath("$.data.history[4].toStatus").value("DOCS_PENDING"));

        // further KYC actions refused after the stage
        mvc.perform(post(kyc(id) + "/PAN").header("Authorization", analyst).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"applicantId\":" + primary + "}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("KYC-101"));

        // every provider call is logged, and logs never contain the raw account number or PAN
        assertThat(jdbc.queryForObject("select count(*) from int_api_log where reference_id like ?", Long.class,
                "%/" + primary + "/%")).isGreaterThanOrEqualTo(2L);
        assertThat(jdbc.queryForObject("select count(*) from int_api_log where request::text like '%50100099991111%'",
                Long.class)).isZero();
    }

    @Test
    void outageNeedsReviewNotFoundCannotBeOverriddenAndRejectPublishesEvent() throws Exception {
        String maker = token("maker");
        String analyst = token("analyst");
        long id = createAndSubmit(maker, panWithDigits("9999")); // vendor outage on PAN
        JsonNode s = awaitCheckState(maker, id, "PAN", "REVIEW");
        assertThat(check(s, "PAN").at("/latest/providerStatus").asText()).isEqualTo("ERROR");
        assertThat(check(s, "PAN").at("/latest/overridable").asBoolean()).isTrue();

        long primary = primaryApplicantId(maker, id);
        s = body(mvc.perform(post(kyc(id) + "/PENNY_DROP").header("Authorization", maker)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"applicantId\":" + primary + ",\"accountNumber\":\"123450000\",\"ifsc\":\"HDFC0000001\"}"))
                .andExpect(status().isOk()));
        JsonNode pd = check(s, "PENNY_DROP");
        assertThat(pd.get("state").asText()).isEqualTo("FAILED");
        assertThat(pd.at("/latest/overridable").asBoolean()).as("NOT_FOUND cannot be overridden").isFalse();
        mvc.perform(post(kyc(id) + "/verifications/" + pd.at("/latest/verificationId").asLong() + "/decision")
                        .header("Authorization", analyst).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"ACCEPTED\",\"remarks\":\"trying anyway\"}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("KYC-103"));

        mvc.perform(post(kyc(id) + "/reject").header("Authorization", analyst).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reasonCode\":\"NOT_A_REASON\"}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("LOS-107"));
        s = body(mvc.perform(post(kyc(id) + "/reject").header("Authorization", analyst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reasonCode\":\"KYC_FAILED\",\"remarks\":\"Bank account invalid\"}"))
                .andExpect(status().isOk()));
        assertThat(s.at("/data/applicationStatus").asText()).isEqualTo("REJECTED");
        assertThat(events.stream(ApplicationRejectedEvent.class))
                .anyMatch(e -> e.applicationId() == id && "KYC_PENDING".equals(e.stage()));
        mvc.perform(get("/api/v1/los/applications/" + id).header("Authorization", maker))
                .andExpect(jsonPath("$.data.rejectionReasonCode").value("KYC_FAILED"));
    }

    @Test
    void bcAgentCanRunButNotDecideOrSeeOthersApplications() throws Exception {
        String maker = token("maker");
        long id = createAndSubmit(maker, panWithDigits("4321"));
        // bcagent did not source this application -> not visible
        mvc.perform(get(kyc(id)).header("Authorization", token("bcagent"))).andExpect(status().isNotFound());
        mvc.perform(post(kyc(id) + "/verifications/1/decision").header("Authorization", token("bcagent"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"ACCEPTED\",\"remarks\":\"xxxxx\"}"))
                .andExpect(status().isForbidden());
    }

    // ------------------------------------------------------------------ helpers

    private static String kyc(long id) {
        return "/api/v1/los/applications/" + id + "/kyc";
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

    private long createAndSubmit(String token, String pan) throws Exception {
        String body = """
                {"channel":"BRANCH","productCode":"PL_SALARIED","branchCode":"PAT001","requestedAmount":300000.00,
                 "tenureMonths":36,"purpose":"MEDICAL","primaryApplicant":{"name":"Asha Verma","dob":"1991-03-15",
                 "pan":"%s","mobile":"9812345678","employmentType":"SALARIED","monthlyIncome":65000.00,
                 "address":{"line1":"12 Gandhi Maidan Road","pincode":"800001"}}}""".formatted(pan);
        long id = body(mvc.perform(post("/api/v1/los/applications").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())).at("/data/applicationId").asLong();
        mvc.perform(post("/api/v1/los/applications/" + id + "/submit").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("KYC_PENDING"));
        return id;
    }

    private static String panWithDigits(String digits) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            sb.append((char) ('A' + r.nextInt(26)));
        }
        return sb.append(digits).append((char) ('A' + r.nextInt(26))).toString();
    }

    private JsonNode body(org.springframework.test.web.servlet.ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private String token(String user) throws Exception {
        String res = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + user + "\",\"password\":\"Secure@123\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return "Bearer " + json.readTree(res).at("/data/accessToken").asText();
    }
}
