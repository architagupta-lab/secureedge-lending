package in.secureedge.lending.los.credit;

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
import org.springframework.test.web.servlet.MockMvc;

/**
 * Stage 4 end to end with the mock bureau. Expected numbers are derived from the mock rules
 * (MockCreditBureauAdapter javadoc) and the seeded STD_RETAIL v1 scorecard.
 */
class CreditApiIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test
    void consentPullAssessExcludeObligationReassessAndSendToUnderwriting() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        // PAN digits 4321: score 650+71=721, 1 active loan EMI 7000, no DPD, 1 enquiry
        long id = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), LosJourney.pan("4321"));
        long primary = j.primaryApplicantId(id);
        j.toCreditAssessment(id);
        String base = "/api/v1/los/applications/" + id;

        JsonNode s = j.body(mvc.perform(get(base + "/credit").header("Authorization", j.analyst)));
        assertThat(s.at("/data/blockers/0").asText()).contains("Bureau report needed");
        assertThat(s.at("/data/actions/canAssess").asBoolean()).isFalse();

        mvc.perform(post(base + "/bureau-pull").header("Authorization", j.analyst).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"applicantId\":" + primary + "}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("CRD-101"));

        mvc.perform(post(base + "/credit/consents").header("Authorization", j.maker).contentType(MediaType.APPLICATION_JSON)
                .content("{\"applicantId\":" + primary + ",\"mode\":\"OTP\",\"reference\":\"OTP-REF-991\"}"))
                .andExpect(status().isOk());
        s = j.body(mvc.perform(post(base + "/bureau-pull").header("Authorization", j.analyst)
                .contentType(MediaType.APPLICATION_JSON).content("{\"applicantId\":" + primary + "}")).andExpect(status().isOk()));
        assertThat(s.at("/data/applicants/0/bureau/score").asInt()).isEqualTo(721);
        assertThat(s.at("/data/applicants/0/bureau/reused").asBoolean()).isFalse();
        assertThat(s.at("/data/obligations").size()).isEqualTo(1);
        assertThat(s.at("/data/obligations/0/emi").decimalValue()).isEqualByComparingTo("7000");

        s = j.body(mvc.perform(post(base + "/eligibility").header("Authorization", j.analyst)).andExpect(status().isOk()));
        // FOIR = (7000 + 9892.80) / 80000 = 0.2112 ; score 65*40+100*10+100*25+100*15+100*10 = 8600 -> 86.00 A
        assertThat(s.at("/data/eligibility/result/foir").decimalValue()).isEqualByComparingTo("0.2112");
        assertThat(s.at("/data/eligibility/result/eligibleAmount/amount").decimalValue()).isEqualByComparingTo("300000");
        assertThat(s.at("/data/score/total").decimalValue()).isEqualByComparingTo("86.00");
        assertThat(s.at("/data/score/grade").asText()).isEqualTo("A");
        assertThat(s.at("/data/score/version").asInt()).isEqualTo(1);
        assertThat(s.at("/data/indicativeRoi").decimalValue()).isEqualByComparingTo("11.5");

        // excluding an obligation needs a reason, and makes the assessment stale
        long obligation = s.at("/data/obligations/0/id").asLong();
        mvc.perform(post(base + "/credit/obligations/" + obligation).header("Authorization", j.analyst)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"considered\":false}"))
                .andExpect(jsonPath("$.code").value("CRD-102"));
        s = j.body(mvc.perform(post(base + "/credit/obligations/" + obligation).header("Authorization", j.analyst)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"considered\":false,\"reason\":\"Foreclosure letter dated 28-Nov seen\"}")));
        assertThat(s.at("/data/assessmentStale").asBoolean()).isTrue();
        mvc.perform(post(base + "/credit/complete").header("Authorization", j.analyst))
                .andExpect(jsonPath("$.code").value("CRD-106"));

        s = j.body(mvc.perform(post(base + "/eligibility").header("Authorization", j.analyst)));
        assertThat(s.at("/data/eligibility/inputs/existingEmis").decimalValue()).isEqualByComparingTo("0");

        // a loan the bureau does not show (declared by the customer) counts in FOIR and makes the assessment stale
        mvc.perform(post(base + "/credit/obligations").header("Authorization", j.analyst).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"applicantId\":999999,\"lender\":\"Co-op society\",\"loanType\":\"PERSONAL\",\"emi\":4500}"))
                .andExpect(jsonPath("$.code").value("CRD-107"));
        s = j.body(mvc.perform(post(base + "/credit/obligations").header("Authorization", j.analyst)
                .contentType(MediaType.APPLICATION_JSON).content("{\"applicantId\":" + primary
                        + ",\"lender\":\"Patna Employees Co-op Society\",\"loanType\":\"PERSONAL\",\"emi\":4500,"
                        + "\"outstanding\":60000,\"remarks\":\"Salary slip deduction\"}")).andExpect(status().isOk()));
        JsonNode declared = null;
        for (JsonNode o : s.at("/data/obligations")) {
            if ("DECLARED".equals(o.get("source").asText())) {
                declared = o;
            }
        }
        assertThat(declared).isNotNull();
        assertThat(declared.get("emi").decimalValue()).isEqualByComparingTo("4500");
        assertThat(declared.get("considered").asBoolean()).isTrue();
        assertThat(s.at("/data/assessmentStale").asBoolean()).isTrue();
        s = j.body(mvc.perform(post(base + "/eligibility").header("Authorization", j.analyst)));
        assertThat(s.at("/data/eligibility/inputs/existingEmis").decimalValue()).isEqualByComparingTo("4500");
        assertThat(jdbc.queryForObject("select count(*) from aud_audit_log where entity_type='LOS_CREDIT' and action = "
                + "'OBLIGATION_DECLARE'", Long.class)).isGreaterThanOrEqualTo(1L);
        mvc.perform(post(base + "/credit/complete").header("Authorization", j.analyst)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"remarks\":\"Strong profile\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("UNDERWRITING"));

        assertThat(jdbc.queryForObject("select count(*) from aud_audit_log where entity_type='LOS_CREDIT' "
                + "and action in ('CONSENT_BUREAU_PULL','BUREAU_PULL','ASSESS','OBLIGATION_EXCLUDE')", Long.class))
                .isGreaterThanOrEqualTo(5L);
        String key = jdbc.queryForObject("select report_storage_key from los_bureau_report where application_id = ?",
                String.class, id);
        assertThat(key).as("raw report stored encrypted").isNotBlank();
    }

    @Test
    void securedGoldLoanIsCappedByLtvAndReusesTheBureauReport() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        String pan = LosJourney.pan("5432");
        long first = j.create(new NewApp("PL_SALARIED", "200000", 24, "5432", "1990-01-01", "70000"), pan);
        long p1 = j.primaryApplicantId(first);
        j.toCreditAssessment(first);
        String b1 = "/api/v1/los/applications/" + first;
        mvc.perform(post(b1 + "/credit/consents").header("Authorization", j.maker).contentType(MediaType.APPLICATION_JSON)
                .content("{\"applicantId\":" + p1 + ",\"mode\":\"SIGNED_FORM\"}"));
        mvc.perform(post(b1 + "/bureau-pull").header("Authorization", j.analyst).contentType(MediaType.APPLICATION_JSON)
                .content("{\"applicantId\":" + p1 + "}")).andExpect(status().isOk());
        long callsBefore = jdbc.queryForObject("select count(*) from int_api_log where system='BUREAU_MOCK'", Long.class);

        // same customer, gold loan: 180000 against gold worth 200000 at 75% LTV -> capped at 150000
        long gold = j.create(new NewApp("GL_GOLD", "180000", 12, "5432", "1990-01-01", "70000"), pan);
        long p2 = j.primaryApplicantId(gold);
        String b2 = "/api/v1/los/applications/" + gold;
        mvc.perform(post(b2 + "/credit/collaterals").header("Authorization", j.maker).contentType(MediaType.APPLICATION_JSON)
                .content("{\"type\":\"GOLD\",\"description\":\"22K ornaments 30.5 g net\",\"marketValue\":200000,"
                        + "\"valuationDate\":\"2026-11-01\",\"valuer\":\"Approved valuer V-17\"}"))
                .andExpect(status().isOk());
        j.toCreditAssessment(gold);
        mvc.perform(post(b2 + "/credit/consents").header("Authorization", j.maker).contentType(MediaType.APPLICATION_JSON)
                .content("{\"applicantId\":" + p2 + ",\"mode\":\"OTP\"}"));
        JsonNode s = j.body(mvc.perform(post(b2 + "/bureau-pull").header("Authorization", j.analyst)
                .contentType(MediaType.APPLICATION_JSON).content("{\"applicantId\":" + p2 + "}")));
        assertThat(s.at("/data/applicants/0/bureau/reused").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from int_api_log where system='BUREAU_MOCK'", Long.class))
                .as("no second paid bureau call").isEqualTo(callsBefore);

        s = j.body(mvc.perform(post(b2 + "/eligibility").header("Authorization", j.analyst)).andExpect(status().isOk()));
        assertThat(s.at("/data/eligibility/result/limitedBy").asText()).isEqualTo("LTV");
        assertThat(s.at("/data/eligibility/result/eligibleAmount/amount").decimalValue()).isEqualByComparingTo("150000");
        assertThat(s.at("/data/eligibility/result/ltv").decimalValue()).isEqualByComparingTo("0.9000");
    }

    @Test
    void autoRejectGradeRejectsWithReasonCode() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        // digits 0035: score 685, 2 loans x EMI 5000, max DPD 30 (no hard reject), 3 enquiries; age 62;
        // FOIR (10000 + 8884.88) / 30000 = 62.9% -> score = 40*40 + 40*10 + 0*25 + 50*15 + 70*10 = 3450 -> 34.50 E
        // (a 60+ DPD profile would be rejected earlier by the SEVERE_DPD hard rule - see UnderwritingSanctionIntegrationTest)
        long id = j.create(new NewApp("PL_SALARIED", "100000", 12, "0035", "1964-03-01", "30000"), LosJourney.pan("0035"));
        long primary = j.primaryApplicantId(id);
        j.toCreditAssessment(id);
        String base = "/api/v1/los/applications/" + id;
        mvc.perform(post(base + "/credit/consents").header("Authorization", j.maker).contentType(MediaType.APPLICATION_JSON)
                .content("{\"applicantId\":" + primary + ",\"mode\":\"DIGITAL\"}"));
        mvc.perform(post(base + "/bureau-pull").header("Authorization", j.analyst).contentType(MediaType.APPLICATION_JSON)
                .content("{\"applicantId\":" + primary + "}"));
        JsonNode s = j.body(mvc.perform(post(base + "/eligibility").header("Authorization", j.analyst)));
        assertThat(s.at("/data/score/total").decimalValue()).isEqualByComparingTo("34.50");
        assertThat(s.at("/data/score/decision").asText()).isEqualTo("AUTO_REJECT");
        mvc.perform(post(base + "/credit/complete").header("Authorization", j.analyst))
                .andExpect(jsonPath("$.data.status").value("REJECTED"));
        mvc.perform(get(base).header("Authorization", j.maker))
                .andExpect(jsonPath("$.data.rejectionReasonCode").value("SCORECARD_REJECT"));
    }
}
