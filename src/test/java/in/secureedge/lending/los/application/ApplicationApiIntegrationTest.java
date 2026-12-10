package in.secureedge.lending.los.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.los.application.api.event.ApplicationSubmittedEvent;
import in.secureedge.lending.support.PostgresIntegrationTest;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;

/** API test of LOS application capture over real HTTP + PostgreSQL + seed data. */
@RecordApplicationEvents
class ApplicationApiIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired ApplicationEvents events;

    private String maker;
    private String pan;

    @BeforeEach
    void setUp() throws Exception {
        maker = token("maker");
        pan = "ZZ" + (char) ('A' + ThreadLocalRandom.current().nextInt(26)) + "QT"
                + String.format("%04d", ThreadLocalRandom.current().nextInt(10000)) + "K";
    }

    @Test
    void fullDraftToKycPendingJourney() throws Exception {
        long id = create(pan);

        mvc.perform(put("/api/v1/los/applications/" + id).header("Authorization", maker)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"productCode":"PL_SALARIED","requestedAmount":350000,"tenureMonths":48,
                                 "purpose":"MEDICAL","employmentType":"SALARIED","employer":"TCS","monthlyIncome":60000}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.loan.indicativeEmi").value(9131.0))
                .andExpect(jsonPath("$.data.actions.canSubmit").value(true));

        mvc.perform(post("/api/v1/los/applications/" + id + "/submit").header("Authorization", maker))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("KYC_PENDING"))
                .andExpect(jsonPath("$.data.history.length()").value(3));

        assertThat(events.stream(ApplicationSubmittedEvent.class))
                .anyMatch(e -> e.applicationId() == id);
        assertThat(jdbc.queryForObject("select count(*) from aud_audit_log where entity_type='LOS_APPLICATION' "
                + "and entity_id=?", Long.class, id)).isGreaterThanOrEqualTo(3L);
        // PII is encrypted at rest
        assertThat(jdbc.queryForObject("select count(*) from cus_customer where pan = ?", Long.class, pan)).isZero();
    }

    @Test
    void duplicateOpenApplicationIsBlocked() throws Exception {
        create(pan);
        mvc.perform(post("/api/v1/los/applications").header("Authorization", maker)
                        .contentType(MediaType.APPLICATION_JSON).content(body(pan, "PAT001")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("LOS-104"));
    }

    @Test
    void makerCannotCreateOutsideOwnBranchAndOthersCannotSeeIt() throws Exception {
        mvc.perform(post("/api/v1/los/applications").header("Authorization", maker)
                        .contentType(MediaType.APPLICATION_JSON).content(body(pan, "DEL001")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SEC-403"));

        long id = create(pan);
        mvc.perform(get("/api/v1/los/applications/" + id).header("Authorization", token("maker2")))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/los/applications/" + id).header("Authorization", token("analyst")))
                .andExpect(status().isOk());
    }

    @Test
    void validationErrorsUseStandardEnvelope() throws Exception {
        mvc.perform(post("/api/v1/los/applications").header("Authorization", maker)
                        .contentType(MediaType.APPLICATION_JSON).content(body("BADPAN", "PAT001")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("COMMON-400"))
                .andExpect(jsonPath("$.errors[0].field").value("primaryApplicant.pan"))
                .andExpect(jsonPath("$.traceId").exists());
    }

    @Test
    void permissionsAreEnforced() throws Exception {
        mvc.perform(post("/api/v1/los/applications").header("Authorization", token("analyst"))
                        .contentType(MediaType.APPLICATION_JSON).content(body(pan, "PAT001")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/los/applications")).andExpect(status().isUnauthorized());
    }

    private long create(String panValue) throws Exception {
        String res = mvc.perform(post("/api/v1/los/applications").header("Authorization", maker)
                        .contentType(MediaType.APPLICATION_JSON).content(body(panValue, "PAT001")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andReturn().getResponse().getContentAsString();
        return json.readTree(res).at("/data/applicationId").asLong();
    }

    private static String body(String panValue, String branch) {
        return """
                {"channel":"BRANCH","productCode":"PL_SALARIED","branchCode":"%s","requestedAmount":300000.00,
                 "tenureMonths":36,"purpose":"MEDICAL","primaryApplicant":{"name":"Ravi Kumar","dob":"1990-04-12",
                 "pan":"%s","mobile":"9876543210","employmentType":"SALARIED","monthlyIncome":55000.00,
                 "address":{"line1":"12 Gandhi Maidan Road","pincode":"800001"}}}"""
                .formatted(branch, panValue);
    }

    private String token(String user) throws Exception {
        String res = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + user + "\",\"password\":\"Secure@123\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode node = json.readTree(res);
        return "Bearer " + node.at("/data/accessToken").asText();
    }
}
