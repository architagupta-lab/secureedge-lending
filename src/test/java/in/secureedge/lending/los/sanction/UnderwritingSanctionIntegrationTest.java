package in.secureedge.lending.los.sanction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.los.sanction.service.SanctionService;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.support.LosJourney;
import in.secureedge.lending.support.LosJourney.NewApp;
import in.secureedge.lending.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Stages 5-6 end to end. Delegation (seed): BRANCH 5L/L1, RO 25L/L2, HO 5Cr/L3.
 * Users: bm @PAT001 (BRANCH), rm @RO-BIH (RO), hocc @HO001 (HO).
 */
class UnderwritingSanctionIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired SanctionService sanctionService;
    @Autowired BusinessDateService businessDate;

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Test
    void cleanCaseToBranchSanctionThenResanctionAndExpiry() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        long id = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), LosJourney.pan("4321"));
        j.toCreditAssessment(id);
        assertThat(j.completeCredit(id)).isEqualTo("UNDERWRITING");
        String base = "/api/v1/los/applications/" + id;

        JsonNode uw = j.body(mvc.perform(post(base + "/policy-check").header("Authorization", j.analyst)));
        assertThat(uw.at("/data/rules").size()).isEqualTo(11);
        assertThat(uw.at("/data/deviations").size()).as("clean profile").isZero();
        assertThat(j.submitUnderwriting(id, "300000", 36)).isEqualTo("PENDING_SANCTION");

        String bm = j.login("bm");
        String rm = j.login("rm");
        JsonNode bmTasks = j.body(mvc.perform(get("/api/v1/tasks/my").header("Authorization", bm)));
        assertThat(bmTasks.toString()).contains("\"entityId\":" + id).contains("\"assignedBranchType\":\"BRANCH\"");
        assertThat(j.body(mvc.perform(get("/api/v1/tasks/my").header("Authorization", rm))).toString())
                .as("RO does not see a branch-level task").doesNotContain("\"entityId\":" + id + ",");

        // maker and analyst have no sanction permission
        mvc.perform(post(base + "/decision").header("Authorization", j.maker).contentType(JSON).content("{\"action\":\"APPROVE\"}"))
                .andExpect(status().isForbidden());
        // ROI below card rate refused
        decide(bm, id, "{\"action\":\"APPROVE\",\"amount\":300000,\"roi\":10.5,\"tenure\":36}")
                .andExpect(jsonPath("$.code").value("SAN-104"));

        JsonNode s = j.body(decide(bm, id, """
                {"action":"APPROVE","amount":300000,"roi":11.5,"tenure":36,"remarks":"Good profile",
                 "conditions":[{"text":"e-NACH mandate registered","type":"PRE_DISBURSAL"},
                               {"text":"Original salary slip for next month","type":"POST_DISBURSAL"}]}""")
                .andExpect(status().isOk()));
        JsonNode t = s.at("/data/sanction/sanctions/0/terms");
        assertThat(t.get("sanctionNo").asText()).matches("SAN/PAT001/\\d{4}/\\d{6}");
        assertThat(t.get("emi").decimalValue()).isEqualByComparingTo("9893");         // 9892.80 rounded to rupee
        assertThat(t.get("processingFee").decimalValue()).isEqualByComparingTo("4500"); // 1.5% of 3L
        assertThat(t.get("feeGst").decimalValue()).isEqualByComparingTo("810.00");
        assertThat(t.get("conditions").size()).isEqualTo(2);
        mvc.perform(get(base).header("Authorization", j.maker)).andExpect(jsonPath("$.data.status").value("SANCTIONED"));
        assertThat(j.body(mvc.perform(get("/api/v1/tasks/my").header("Authorization", bm))).toString())
                .as("task closed").doesNotContain("\"entityId\":" + id + ",");

        // re-sanction: new row, previous SUPERSEDED, never edited
        s = j.body(mvc.perform(post(base + "/sanction/revise").header("Authorization", bm).contentType(JSON)
                .content("{\"amount\":280000,\"roi\":11.5,\"tenure\":36,\"remarks\":\"Customer asked for lower amount\"}"))
                .andExpect(status().isOk()));
        assertThat(s.at("/data/sanctions/0/terms/status").asText()).isEqualTo("ACTIVE");
        assertThat(s.at("/data/sanctions/0/terms/amount").decimalValue()).isEqualByComparingTo("280000");
        assertThat(s.at("/data/sanctions/1/terms/status").asText()).isEqualTo("SUPERSEDED");
        assertThat(s.at("/data/sanctions/1/terms/amount").decimalValue()).isEqualByComparingTo("300000");

        // validity: expiring at business date + 31 days moves the application to EXPIRED
        int expired = sanctionService.expireDue(businessDate.today().plusDays(31));
        assertThat(expired).isGreaterThanOrEqualTo(1);
        mvc.perform(get(base).header("Authorization", j.maker)).andExpect(jsonPath("$.data.status").value("EXPIRED"));
    }

    @Test
    void levelTwoDeviationNeedsRegionalOfficeAndBranchCannotApprove() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        // digits 0020: score 670 (< 700 -> MIN_BUREAU_SCORE L2), 2 loans EMI 11000 each, DPD 30, 0 enquiries
        long id = j.create(new NewApp("PL_SALARIED", "300000", 36, "0020", "1987-07-07", "80000"), LosJourney.pan("0020"));
        j.toCreditAssessment(id);
        assertThat(j.completeCredit(id)).isEqualTo("UNDERWRITING");
        String base = "/api/v1/los/applications/" + id;

        JsonNode uw = j.body(mvc.perform(post(base + "/policy-check").header("Authorization", j.analyst)));
        assertThat(uw.at("/data/deviations").size()).isEqualTo(1);
        assertThat(uw.at("/data/deviations/0/ruleCode").asText()).isEqualTo("MIN_BUREAU_SCORE");
        assertThat(uw.at("/data/deviations/0/level").asInt()).isEqualTo(2);
        assertThat(uw.at("/data/deviations/0/actual").asText()).isEqualTo("bureauScore=670");
        mvc.perform(post(base + "/underwriting/submit").header("Authorization", j.analyst))
                .andExpect(jsonPath("$.code").value("UW-104"));

        assertThat(j.submitUnderwriting(id, "300000", 36)).isEqualTo("DEVIATION_APPROVAL");
        long devId = j.body(mvc.perform(get(base + "/underwriting").header("Authorization", j.analyst)))
                .at("/data/deviations/0/id").asLong();

        String bm = j.login("bm");
        String rm = j.login("rm");
        mvc.perform(post(base + "/deviations/" + devId + "/decision").header("Authorization", bm).contentType(JSON)
                        .content("{\"decision\":\"APPROVE\",\"remarks\":\"Looks fine\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("WF-101"));
        assertThat(j.body(mvc.perform(get("/api/v1/tasks/my").header("Authorization", rm))).toString())
                .contains("\"stage\":\"DEVIATION_APPROVAL\"");

        JsonNode r = j.body(mvc.perform(post(base + "/deviations/" + devId + "/decision").header("Authorization", rm)
                .contentType(JSON).content("{\"decision\":\"APPROVE\",\"remarks\":\"Score close to cut-off, FOIR comfortable\"}"))
                .andExpect(status().isOk()));
        assertThat(r.at("/data/status").asText()).isEqualTo("PENDING_SANCTION");

        // sanction needs L2 authority: branch manager is blocked, regional office approves
        decide(bm, id, "{\"action\":\"APPROVE\",\"amount\":300000,\"roi\":12.5,\"tenure\":36}")
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("WF-101"));
        JsonNode rec = j.body(decide(bm, id, "{\"action\":\"RECOMMEND\",\"amount\":300000,\"remarks\":\"Recommend approval\"}"));
        assertThat(rec.at("/data/result").asText()).isEqualTo("RECOMMENDED_TO_RO");
        JsonNode s = j.body(decide(rm, id, "{\"action\":\"APPROVE\",\"amount\":300000,\"roi\":12.5,\"tenure\":36}")
                .andExpect(status().isOk()));
        assertThat(s.at("/data/sanction/sanctions/0/terms/roi").decimalValue()).isEqualByComparingTo("12.5");
        assertThat(s.at("/data/sanction/approvedDeviationLevel").asInt()).isEqualTo(2);
    }

    @Test
    void sendBackQueryIsAnsweredAndCaseReturnsToUnderwriting() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        long id = j.create(new NewApp("PL_SALARIED", "250000", 24, "4567", "1985-02-02", "90000"), LosJourney.pan("4567"));
        j.toCreditAssessment(id);
        j.completeCredit(id);
        j.submitUnderwriting(id, "250000", 24);
        String base = "/api/v1/los/applications/" + id;
        String bm = j.login("bm");
        decide(bm, id, "{\"action\":\"SEND_BACK\",\"remarks\":\"Please confirm employer category\"}")
                .andExpect(jsonPath("$.data.result").value("QUERY_RAISED"));
        assertThat(j.body(mvc.perform(get("/api/v1/tasks/my").header("Authorization", j.analyst))).toString())
                .contains("Please confirm employer category");
        mvc.perform(post(base + "/query/resolve").header("Authorization", j.analyst).contentType(JSON)
                        .content("{\"response\":\"Employer is a listed company, category A\",\"target\":\"UNDERWRITING\"}"))
                .andExpect(status().isOk());
        mvc.perform(get(base).header("Authorization", j.maker)).andExpect(jsonPath("$.data.status").value("UNDERWRITING"));
    }

    @Test
    void makerWhoIsAlsoSanctioningAuthorityCannotSanctionOwnCase() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        String admin = j.login("admin");
        String branchId = j.body(mvc.perform(get("/api/v1/admin/branches").header("Authorization", admin)))
                .findValues("code").stream().anyMatch(n -> n.asText().equals("PAT001"))
                ? jdbc.queryForObject("select id::text from mst_branch where code='PAT001'", String.class) : null;
        String uname = "dual" + System.nanoTime() % 100000;
        mvc.perform(post("/api/v1/admin/users").header("Authorization", admin).contentType(JSON).content("""
                {"username":"%s","fullName":"Dual Role User","branchId":%s,
                 "roles":["BRANCH_OFFICER","SANCTIONING_AUTHORITY"],"temporaryPassword":"Temp#Pass2026"}"""
                .formatted(uname, branchId))).andExpect(status().isCreated());
        String tmp = j.body(mvc.perform(post("/api/v1/auth/login").contentType(JSON)
                .content("{\"username\":\"" + uname + "\",\"password\":\"Temp#Pass2026\"}"))).at("/data/accessToken").asText();
        String dual = "Bearer " + j.body(mvc.perform(post("/api/v1/auth/change-password").header("Authorization", "Bearer " + tmp)
                .contentType(JSON).content("{\"currentPassword\":\"Temp#Pass2026\",\"newPassword\":\"Dual#Role2026x\"}")))
                .at("/data/accessToken").asText();

        String body = """
                {"channel":"BRANCH","productCode":"PL_SALARIED","branchCode":"PAT001","requestedAmount":200000,"tenureMonths":24,
                 "purpose":"MEDICAL","primaryApplicant":{"name":"Self Made","dob":"1986-06-06","pan":"%s","mobile":"9812300099",
                 "employmentType":"SALARIED","monthlyIncome":90000,
                 "address":{"line1":"12 Gandhi Maidan Road","pincode":"800001"}}}""".formatted(LosJourney.pan("4655"));
        long id = j.body(mvc.perform(post("/api/v1/los/applications").header("Authorization", dual).contentType(JSON)
                .content(body)).andExpect(status().isCreated())).at("/data/applicationId").asLong();
        j.toCreditAssessmentAs(id, dual);
        j.completeCredit(id);
        j.submitUnderwriting(id, "200000", 24);
        decide(dual, id, "{\"action\":\"APPROVE\",\"amount\":200000,\"roi\":11.5,\"tenure\":24}")
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("SAN-107"));
    }

    @Test
    void hardRejectRuleRejectsAtCreditAssessment() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        // digits 0011: 60 DPD in last 12 months -> SEVERE_DPD hard reject (grade C, so not a scorecard reject)
        long id = j.create(new NewApp("PL_SALARIED", "300000", 36, "0011", "1987-07-07", "80000"), LosJourney.pan("0011"));
        j.toCreditAssessment(id);
        assertThat(j.completeCredit(id)).isEqualTo("REJECTED");
        mvc.perform(get("/api/v1/los/applications/" + id).header("Authorization", j.maker))
                .andExpect(jsonPath("$.data.rejectionReasonCode").value("DPD_HISTORY"));
    }

    private org.springframework.test.web.servlet.ResultActions decide(String token, long id, String body) throws Exception {
        return mvc.perform(post("/api/v1/los/applications/" + id + "/decision").header("Authorization", token)
                .contentType(JSON).content(body));
    }
}
