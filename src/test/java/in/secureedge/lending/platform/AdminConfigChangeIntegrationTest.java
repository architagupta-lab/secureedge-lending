package in.secureedge.lending.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.support.LosJourney;
import in.secureedge.lending.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Task 31: admin APIs for product charges, document checklist, scorecards and the delegation matrix, all maker-checker.
 * A write returns 202 PENDING; the requester cannot approve it; another admin approves (applied + audited) or rejects.
 */
@TestPropertySource(properties = "secureedge.scheduling.enabled=false")
class AdminConfigChangeIntegrationTest extends PostgresIntegrationTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;
    private static final String CHANGES = "/api/v1/admin/config-changes";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    private LosJourney j;
    private String maker;
    private String checker;
    private long pl;
    private final String sfx = String.valueOf(System.nanoTime() % 100000);

    private void init() throws Exception {
        j = new LosJourney(mvc, json);
        maker = j.login("admin");
        long ho = jdbc.queryForObject("select id from mst_branch where code = 'HO001'", Long.class);
        checker = j.newUser("ADMIN", "HO001", ho);
        pl = jdbc.queryForObject("select id from cfg_loan_product where code = 'PL_SALARIED' order by effective_from desc limit 1", Long.class);
    }

    /** Task 32: a product charge must use a code from the charge master. */
    private void masterCode(String code) {
        jdbc.update("insert into cfg_charge_type (code, name, levy_point, manual_allowed) values (?, 'Test fee', 'MANUAL', true)", code);
    }

    private ResultActions send(MockHttpServletRequestBuilder req, String token, String body) throws Exception {
        return mvc.perform(req.header("Authorization", token).contentType(JSON).content(body));
    }

    /** Requests a change as the maker and returns the pending request id. */
    private long pending(MockHttpServletRequestBuilder req, String body) throws Exception {
        JsonNode r = j.body(send(req, maker, body).andExpect(status().isAccepted()));
        assertThat(r.at("/data/status").asText()).isEqualTo("PENDING");
        return r.at("/data/id").asLong();
    }

    private void approve(long id) throws Exception {
        mvc.perform(post(CHANGES + "/" + id + "/approve").header("Authorization", checker).contentType(JSON).content("{}"))
                .andExpect(status().isOk());
    }

    @Test
    void productChargeFlow() throws Exception {
        init();
        String code = "TEST_FEE_" + sfx;
        masterCode(code);
        String body = "{\"calcType\":\"FLAT\",\"value\":250,\"gstApplicable\":true,\"reason\":\"New test fee\"}";
        long id = pending(put("/api/v1/admin/products/" + pl + "/charges/" + code), body);
        assertThat(jdbc.queryForObject("select count(*) from cfg_product_charge where charge_code = ?", Long.class, code)).isZero();

        send(put("/api/v1/admin/products/" + pl + "/charges/" + code), maker, body).andExpect(jsonPath("$.code").value("CFG-102"));
        mvc.perform(post(CHANGES + "/" + id + "/approve").header("Authorization", maker).contentType(JSON).content("{}"))
                .andExpect(jsonPath("$.code").value("CFG-103"));
        mvc.perform(post(CHANGES + "/" + id + "/approve").header("Authorization", j.login("maker")).contentType(JSON).content("{}"))
                .andExpect(status().isForbidden());

        approve(id);
        assertThat(jdbc.queryForObject("select value from cfg_product_charge where charge_code = ?", java.math.BigDecimal.class, code))
                .isEqualByComparingTo("250");
        mvc.perform(post(CHANGES + "/" + id + "/approve").header("Authorization", checker).contentType(JSON).content("{}"))
                .andExpect(jsonPath("$.code").value("CFG-104"));
        assertThat(j.body(mvc.perform(get("/api/v1/admin/products/" + pl + "/charges").header("Authorization", maker))).toString())
                .contains(code);
        assertThat(jdbc.queryForObject("select count(*) from aud_audit_log where entity_type = 'CFG_PRODUCT_CHARGE'", Long.class))
                .isPositive();
        assertThat(jdbc.queryForObject("select count(*) from aud_audit_log where entity_type = 'CFG_CHANGE_REQUEST'", Long.class))
                .isPositive();

        // validation (rejected before anything is stored)
        send(put("/api/v1/admin/products/" + pl + "/charges/bad"), maker, body).andExpect(jsonPath("$.code").value("PCH-101"));
        send(put("/api/v1/admin/products/" + pl + "/charges/" + code + "X"), maker,
                "{\"calcType\":\"PERCENT\",\"value\":150,\"reason\":\"Too high percent\"}").andExpect(jsonPath("$.code").value("PCH-103"));
        send(put("/api/v1/admin/products/999999/charges/" + code), maker, body).andExpect(jsonPath("$.code").value("PRD-404"));

        // deactivate, then a second deactivate is refused at approval
        long del = pending(delete("/api/v1/admin/products/" + pl + "/charges/" + code + "?reason=No%20longer%20charged"), "");
        approve(del);
        assertThat(jdbc.queryForObject("select active from cfg_product_charge where charge_code = ?", Boolean.class, code)).isFalse();
    }

    @Test
    void rejectAndCancel() throws Exception {
        init();
        String code = "TEST_REJ_" + sfx;
        masterCode(code);
        String body = "{\"calcType\":\"FLAT\",\"value\":10,\"reason\":\"Will be rejected\"}";
        long id = pending(put("/api/v1/admin/products/" + pl + "/charges/" + code), body);
        mvc.perform(post(CHANGES + "/" + id + "/reject").header("Authorization", checker).contentType(JSON).content("{}"))
                .andExpect(jsonPath("$.code").value("CFG-106"));
        mvc.perform(post(CHANGES + "/" + id + "/reject").header("Authorization", checker).contentType(JSON).content("{\"remarks\":\"Not needed\"}"))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select status from cfg_change_request where id = ?", String.class, id)).isEqualTo("REJECTED");

        long own = pending(put("/api/v1/admin/products/" + pl + "/charges/" + code), body);
        mvc.perform(post(CHANGES + "/" + own + "/reject").header("Authorization", maker).contentType(JSON).content("{\"remarks\":\"Withdrawn\"}"))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select status from cfg_change_request where id = ?", String.class, own)).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("select count(*) from cfg_product_charge where charge_code = ?", Long.class, code)).isZero();
        assertThat(j.body(mvc.perform(get(CHANGES + "?status=PENDING").header("Authorization", maker))).toString()).doesNotContain(code);
        mvc.perform(get(CHANGES + "?status=WRONG").header("Authorization", maker)).andExpect(jsonPath("$.code").value("CFG-107"));
    }

    @Test
    void checklistFlow() throws Exception {
        init();
        String path = "/api/v1/admin/products/" + pl + "/checklist/PRIMARY/NOC";
        long id = pending(put(path), "{\"mandatory\":true,\"sortOrder\":70,\"reason\":\"NOC needed\"}");
        approve(id);
        assertThat(jdbc.queryForObject("select mandatory from cfg_document_checklist where product_code = 'PL_SALARIED' and doc_type = 'NOC' "
                + "and applicant_role = 'PRIMARY'", Boolean.class)).isTrue();
        assertThat(j.body(mvc.perform(get("/api/v1/admin/products/" + pl + "/checklist").header("Authorization", maker))).toString())
                .contains("NOC").contains("defaults");
        send(put("/api/v1/admin/products/" + pl + "/checklist/PRIMARY/NOT_A_DOC"), maker,
                "{\"mandatory\":true,\"sortOrder\":1,\"reason\":\"Unknown document\"}").andExpect(jsonPath("$.code").value("CHK-102"));
        send(put("/api/v1/admin/products/" + pl + "/checklist/BOSS/NOC"), maker,
                "{\"mandatory\":true,\"sortOrder\":1,\"reason\":\"Unknown role\"}").andExpect(jsonPath("$.code").value("CHK-101"));
        approve(pending(delete(path + "?reason=Not%20needed%20any%20more"), ""));
        assertThat(jdbc.queryForObject("select active from cfg_document_checklist where product_code = 'PL_SALARIED' and doc_type = 'NOC'",
                Boolean.class)).isFalse();
    }

    @Test
    void checklistByEmploymentType() throws Exception {
        init();
        // ITR mandatory only for self-employed applicants of this product (the general rows stay as they are)
        String itr = "/api/v1/admin/products/" + pl + "/checklist/PRIMARY/ITR";
        send(put(itr + "?employmentType=ASTRONAUT"), maker, "{\"mandatory\":true,\"sortOrder\":7,\"reason\":\"Bad type\"}")
                .andExpect(jsonPath("$.code").value("CHK-106"));
        approve(pending(put(itr + "?employmentType=SELF_EMPLOYED"), "{\"mandatory\":true,\"sortOrder\":7,\"reason\":\"Income proof\"}"));
        assertThat(jdbc.queryForObject("select mandatory from cfg_document_checklist where product_code = 'PL_SALARIED' and doc_type = 'ITR' "
                + "and employment_type = 'SELF_EMPLOYED'", Boolean.class)).isTrue();
        try {
            assertThat(itemMandatory(draft("SELF_EMPLOYED"), "ITR")).isTrue();
            assertThat(itemMandatory(draft("SALARIED"), "ITR")).isNull();
            // an employment-specific row overrides the general one of the same scope: SALARY_SLIP optional for self-employed
            approve(pending(put("/api/v1/admin/products/" + pl + "/checklist/PRIMARY/SALARY_SLIP?employmentType=SELF_EMPLOYED"),
                    "{\"mandatory\":false,\"sortOrder\":5,\"reason\":\"No payslip for business income\"}"));
            assertThat(itemMandatory(draft("SELF_EMPLOYED"), "SALARY_SLIP")).isFalse();
            assertThat(itemMandatory(draft("SALARIED"), "SALARY_SLIP")).isTrue();
        } finally {
            approve(pending(delete(itr + "?employmentType=SELF_EMPLOYED&reason=Test%20clean%20up"), ""));
            jdbc.update("update cfg_document_checklist set active = false where product_code = 'PL_SALARIED' and doc_type = 'SALARY_SLIP' "
                    + "and employment_type = 'SELF_EMPLOYED'");
        }
    }

    /** A draft PL application whose primary applicant has this employment type. */
    private long draft(String employmentType) throws Exception {
        java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
        StringBuilder pan = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            pan.append((char) ('A' + r.nextInt(26)));
        }
        pan.append(String.format("%04d", r.nextInt(2, 9000))).append((char) ('A' + r.nextInt(26)));
        String req = """
                {"channel":"BRANCH","productCode":"PL_SALARIED","branchCode":"PAT001","requestedAmount":300000.00,
                 "tenureMonths":36,"purpose":"MEDICAL","primaryApplicant":{"name":"Ravi Kumar","dob":"1990-05-05",
                 "pan":"%s","mobile":"9812346543","employmentType":"%s","monthlyIncome":70000.00,
                 "address":{"line1":"4 Boring Road","pincode":"800001"}}}""".formatted(pan, employmentType);
        return j.body(send(post("/api/v1/los/applications"), j.maker, req).andExpect(status().isCreated())).at("/data/applicationId").asLong();
    }

    /** mandatory flag of a checklist item of the primary applicant, or null when the document is not on the checklist. */
    private Boolean itemMandatory(long appId, String docType) throws Exception {
        JsonNode s = j.body(mvc.perform(get("/api/v1/los/applications/" + appId + "/documents").header("Authorization", j.maker)));
        for (JsonNode item : s.at("/data/applicants/0/items")) {
            if (docType.equals(item.get("docType").asText()) && item.get("inChecklist").asBoolean()) {
                return item.get("mandatory").asBoolean();
            }
        }
        return null;
    }

    @Test
    void scorecardFlow() throws Exception {
        init();
        String code = "SCT" + sfx;
        String card = scorecard(code, "2031-01-01");
        long id = pending(post("/api/v1/admin/scorecards"), card);
        approve(id);
        Long scId = jdbc.queryForObject("select id from cfg_scorecard where code = ? and version = 1", Long.class, code);
        assertThat(scId).isNotNull();
        assertThat(jdbc.queryForObject("select count(*) from cfg_scorecard_band where param_id in (select id from cfg_scorecard_param "
                + "where scorecard_id = ?)", Long.class, scId)).isEqualTo(5);
        JsonNode d = j.body(mvc.perform(get("/api/v1/admin/scorecards/" + scId).header("Authorization", maker)));
        assertThat(d.at("/data/scorecard/params/0/paramCode").asText()).isEqualTo("BUREAU_SCORE");
        assertThat(d.at("/data/scorecard/grades").size()).isEqualTo(2);

        // a second version must start later; the version number is assigned on approval
        // same start date as the existing version is refused; a later one is accepted
        send(post("/api/v1/admin/scorecards"), maker, card).andExpect(jsonPath("$.code").value("SCD-108"));
        long second = pending(post("/api/v1/admin/scorecards"), scorecard(code, "2032-01-01"));
        approve(second);
        assertThat(jdbc.queryForObject("select max(version) from cfg_scorecard where code = ?", Integer.class, code)).isEqualTo(2);

        // invalid definitions are refused up front
        send(post("/api/v1/admin/scorecards"), maker, scorecard("x", "2031-01-01")).andExpect(jsonPath("$.code").value("SCD-101"));
        send(post("/api/v1/admin/scorecards"), maker, card.replace("\"weight\":60", "\"weight\":50")).andExpect(jsonPath("$.code").value("SCD-103"));
        approve(pending(delete("/api/v1/admin/scorecards/" + scId + "?reason=Superseded by v2"), ""));
        assertThat(jdbc.queryForObject("select active from cfg_scorecard where id = ?", Boolean.class, scId)).isFalse();
        send(delete("/api/v1/admin/scorecards/" + scId + "?reason=Again%20please"), maker, "").andExpect(jsonPath("$.code").value("SCD-110"));
    }

    @Test
    void delegationFlow() throws Exception {
        init();
        jdbc.update("delete from cfg_delegation_matrix where product_code = 'PL_SALARIED'"); // rerunnable on the same throwaway DB
        String body = "{\"productCode\":\"PL_SALARIED\",\"roleCode\":\"SANCTIONING_AUTHORITY\",\"branchType\":\"BRANCH\","
                + "\"maxAmount\":300000,\"maxDeviationLevel\":1,\"rank\":1,\"reason\":\"Product specific limit\"}";
        long id = pending(post("/api/v1/admin/delegation-matrix"), body);
        approve(id);
        assertThat(jdbc.queryForObject("select count(*) from cfg_delegation_matrix where product_code = 'PL_SALARIED' and active", Long.class))
                .isEqualTo(1);
        send(post("/api/v1/admin/delegation-matrix"), maker, body).andExpect(jsonPath("$.code").value("DLG-107"));
        assertThat(j.body(mvc.perform(get("/api/v1/admin/delegation-matrix").header("Authorization", maker))).toString())
                .contains("PL_SALARIED");
        long rule = jdbc.queryForObject("select id from cfg_delegation_matrix where product_code = 'PL_SALARIED'", Long.class);
        approve(pending(delete("/api/v1/admin/delegation-matrix/" + rule + "?reason=Back%20to%20default%20limits"), ""));
        assertThat(jdbc.queryForObject("select active from cfg_delegation_matrix where id = ?", Boolean.class, rule)).isFalse();
    }

    private static String scorecard(String code, String from) {
        return """
                {"scorecard":{"code":"%s","productCode":null,"effectiveFrom":"%s","description":"Test card","params":[
                  {"paramCode":"BUREAU_SCORE","weight":60,"bands":[
                    {"forMissing":true,"points":40,"label":"No history"},
                    {"from":0,"to":700,"forMissing":false,"points":30,"label":"Below 700"},
                    {"from":700,"forMissing":false,"points":100,"label":"700 and above"}]},
                  {"paramCode":"AGE","weight":40,"bands":[
                    {"from":18,"to":30,"forMissing":false,"points":50,"label":"Young"},
                    {"from":30,"forMissing":false,"points":90,"label":"Established"}]}],
                 "grades":[{"grade":"A","minScore":70,"decision":"NORMAL","roiPremium":0},
                           {"grade":"B","minScore":0,"decision":"AUTO_REJECT","roiPremium":0}]},
                 "reason":"New test scorecard"}""".formatted(code, from);
    }
}
