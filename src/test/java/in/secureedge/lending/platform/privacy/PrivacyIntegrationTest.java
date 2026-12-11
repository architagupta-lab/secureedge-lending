package in.secureedge.lending.platform.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.support.LosJourney;
import in.secureedge.lending.support.LosJourney.NewApp;
import in.secureedge.lending.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** DPDP: notice before consent, consent per purpose with withdrawal (and its effects), data requests with maker-checker. */
@TestPropertySource(properties = "secureedge.scheduling.enabled=false")
class PrivacyIntegrationTest extends PostgresIntegrationTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    private ResultActions send(MockHttpServletRequestBuilder req, String token, String body) throws Exception {
        return mvc.perform(req.header("Authorization", token).contentType(JSON).content(body));
    }

    @Test
    void noticeThenConsentWithdrawalStopsBureauPullAndAi() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        long app = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), LosJourney.pan("4321"));
        long customer = jdbc.queryForObject("select customer_id from los_applicant where application_id = ? and role = 'PRIMARY'",
                Long.class, app);
        String base = "/api/v1/customers/" + customer;

        assertThat(j.body(mvc.perform(get("/api/v1/privacy/notice?language=hi").header("Authorization", j.maker)))
                .at("/data/language").asText()).isEqualTo("hi");
        int version = j.body(mvc.perform(get("/api/v1/privacy/notice").header("Authorization", j.maker))).at("/data/version").asInt();

        // consent needs the notice first
        send(post(base + "/consents"), j.maker, "{\"purpose\":\"AI_PROCESSING\",\"mode\":\"OTP\"}")
                .andExpect(jsonPath("$.code").value("PRV-105"));
        send(post(base + "/privacy/notice-ack"), j.maker, "{\"language\":\"en\",\"mode\":\"SIGNED_FORM\",\"reference\":\"FORM-77\","
                + "\"applicationId\":" + app + "}").andExpect(status().isOk());
        JsonNode p = j.body(send(post(base + "/consents"), j.maker,
                "{\"purpose\":\"AI_PROCESSING\",\"mode\":\"OTP\",\"reference\":\"OTP-1\"}").andExpect(status().isOk()));
        assertThat(p.at("/data/noticeDue").asBoolean()).isFalse();
        assertThat(p.at("/data/acknowledgedNoticeVersion").asInt()).isEqualTo(version);
        assertThat(state(p, "AI_PROCESSING").get("status").asText()).isEqualTo("GIVEN");
        assertThat(jdbc.queryForObject("select ai_consent from com_preference where customer_id = ?", Boolean.class, customer))
                .isTrue();
        send(post(base + "/consents"), j.maker, "{\"purpose\":\"TELEPATHY\",\"mode\":\"OTP\"}")
                .andExpect(jsonPath("$.code").value("PRV-102"));

        // withdrawal: reason needed; KYC cannot be withdrawn while the loan runs; AI consent switches off
        long aiConsent = state(p, "AI_PROCESSING").get("consentId").asLong();
        send(post(base + "/consents/" + aiConsent + "/withdraw"), j.maker, "{\"reason\":\"no\"}")
                .andExpect(jsonPath("$.code").value("PRV-104"));
        p = j.body(send(post(base + "/consents/" + aiConsent + "/withdraw"), j.maker, "{\"reason\":\"Does not want bot calls\"}")
                .andExpect(status().isOk()));
        assertThat(state(p, "AI_PROCESSING").get("status").asText()).isEqualTo("WITHDRAWN");
        assertThat(jdbc.queryForObject("select ai_consent from com_preference where customer_id = ?", Boolean.class, customer))
                .isFalse();
        long kyc = j.body(send(post(base + "/consents"), j.maker, "{\"purpose\":\"KYC_VERIFICATION\",\"mode\":\"OTP\"}"))
                .at("/data/consents/0/id").asLong();
        send(post(base + "/consents/" + kyc + "/withdraw"), j.maker, "{\"reason\":\"Wants to stop KYC\"}")
                .andExpect(jsonPath("$.code").value("PRV-104"));

        // the bureau consent captured in credit lands in the register; withdrawing it stops the bureau pull
        j.toCreditAssessment(app);
        long applicant = j.primaryApplicantId(app);
        String los = "/api/v1/los/applications/" + app;
        send(post(los + "/credit/consents"), j.maker, "{\"applicantId\":" + applicant + ",\"mode\":\"OTP\"}").andExpect(status().isOk());
        p = j.body(mvc.perform(get(base + "/privacy").header("Authorization", j.maker)));
        JsonNode bureau = state(p, "BUREAU_PULL");
        assertThat(bureau.get("status").asText()).isEqualTo("GIVEN");
        send(post(base + "/consents/" + bureau.get("consentId").asLong() + "/withdraw"), j.maker,
                "{\"reason\":\"Customer revoked bureau consent\"}").andExpect(status().isOk());
        send(post(los + "/bureau-pull"), j.analyst, "{\"applicantId\":" + applicant + "}")
                .andExpect(jsonPath("$.code").value("CRD-109"));
        // a fresh consent allows it again
        send(post(los + "/credit/consents"), j.maker, "{\"applicantId\":" + applicant + ",\"mode\":\"OTP\"}").andExpect(status().isOk());
        send(post(los + "/bureau-pull"), j.analyst, "{\"applicantId\":" + applicant + "}").andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from aud_audit_log where entity_type = 'PRIVACY' and action = "
                + "'CONSENT_WITHDRAWN'", Long.class)).isGreaterThanOrEqualTo(2L);
    }

    @Test
    void accessRequestGetsADataSummaryAndIsClosedByAnotherOfficer() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        long app = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), LosJourney.pan("4321"));
        j.toCreditAssessment(app);
        long customer = jdbc.queryForObject("select customer_id from los_applicant where application_id = ? and role = 'PRIMARY'",
                Long.class, app);
        String ops = j.login("ops");

        send(post("/api/v1/customers/" + customer + "/privacy-requests"), j.maker,
                "{\"type\":\"GOSSIP\",\"channel\":\"BRANCH\",\"details\":\"What do you hold?\"}").andExpect(jsonPath("$.code").value("PRV-106"));
        JsonNode r = j.body(send(post("/api/v1/customers/" + customer + "/privacy-requests"), j.maker,
                "{\"type\":\"ACCESS\",\"channel\":\"BRANCH\",\"details\":\"Customer wants to know what data we hold and with whom\"}")
                .andExpect(status().isCreated()));
        long id = r.at("/data/id").asLong();
        assertThat(r.at("/data/requestNo").asText()).startsWith("DPR/");
        assertThat(r.at("/data/status").asText()).isEqualTo("OPEN");
        String req = "/api/v1/privacy-requests/" + id;

        // cannot complete an access request without the summary; the maker cannot close it
        send(post(req + "/decision"), ops, "{\"decision\":\"COMPLETED\",\"resolution\":\"Summary handed over at branch\"}")
                .andExpect(jsonPath("$.code").value("PRV-107"));
        mvc.perform(post(req + "/data-summary").header("Authorization", j.maker)).andExpect(status().isOk());
        byte[] pdf = mvc.perform(get(req + "/data-summary").header("Authorization", j.maker)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(pdf, 0, 5, java.nio.charset.StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
        send(post(req + "/decision"), j.maker, "{\"decision\":\"COMPLETED\",\"resolution\":\"Summary handed over at branch\"}")
                .andExpect(status().isForbidden());
        assertThat(j.body(mvc.perform(get("/api/v1/privacy-requests").header("Authorization", ops))).toString())
                .contains(r.at("/data/requestNo").asText());
        JsonNode done = j.body(send(post(req + "/decision"), ops,
                "{\"decision\":\"COMPLETED\",\"resolution\":\"Summary handed over at branch on request\"}").andExpect(status().isOk()));
        assertThat(done.at("/data/status").asText()).isEqualTo("COMPLETED");
        send(post(req + "/decision"), ops, "{\"decision\":\"REJECTED\",\"resolution\":\"Second decision not allowed\"}")
                .andExpect(jsonPath("$.code").value("PRV-107"));
        assertThat(jdbc.queryForObject("select count(*) from doc_document where owner_type = 'PRIVACY_REQUEST' and owner_id = ? "
                + "and doc_type = 'DATA_SUMMARY'", Long.class, id)).isEqualTo(1L);
    }

    @Test
    void makerCannotCloseOwnRequestAndAdminPublishesNotice() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        long app = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), LosJourney.pan("4321"));
        long customer = jdbc.queryForObject("select customer_id from los_applicant where application_id = ? and role = 'PRIMARY'",
                Long.class, app);
        String ops = j.login("ops");
        long id = j.body(send(post("/api/v1/customers/" + customer + "/privacy-requests"), ops,
                "{\"type\":\"CORRECTION\",\"channel\":\"EMAIL\",\"details\":\"Spelling of name is wrong\"}")).at("/data/id").asLong();
        send(post("/api/v1/privacy-requests/" + id + "/decision"), ops,
                "{\"decision\":\"COMPLETED\",\"resolution\":\"Name corrected in CIF\"}").andExpect(jsonPath("$.code").value("PRV-109"));

        String admin = j.login("admin");
        int before = j.body(mvc.perform(get("/api/v1/privacy/notice").header("Authorization", admin))).at("/data/version").asInt();
        send(post("/api/v1/admin/privacy/notices"), j.maker, "{\"title\":\"x\",\"body\":\"y\"}").andExpect(status().isForbidden());
        JsonNode n = j.body(send(post("/api/v1/admin/privacy/notices"), admin,
                "{\"title\":\"Privacy notice\",\"body\":\"Approved text v2\"}").andExpect(status().isCreated()));
        assertThat(n.at("/data/version").asInt()).isEqualTo(before + 1);
        assertThat(n.at("/data/placeholder").asBoolean()).isFalse();
        JsonNode p = j.body(mvc.perform(get("/api/v1/customers/" + customer + "/privacy").header("Authorization", j.maker)));
        assertThat(p.at("/data/noticeDue").asBoolean()).isTrue();
    }

    private static JsonNode state(JsonNode summary, String purpose) {
        for (JsonNode s : summary.at("/data/purposes")) {
            if (purpose.equals(s.get("purpose").asText())) {
                return s;
            }
        }
        throw new AssertionError("no purpose " + purpose);
    }
}
