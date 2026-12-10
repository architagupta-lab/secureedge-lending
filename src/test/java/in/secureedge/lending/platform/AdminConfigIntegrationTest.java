package in.secureedge.lending.platform;

import static org.assertj.core.api.Assertions.assertThat;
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

/**
 * Admin configuration that drives money and access: products (rates, limits, versions), branch hierarchy, masters,
 * policy rules (safe expressions, versions) and users (roles, password policy, deactivation). Validation rules are
 * each exercised; only admins can change them.
 */
@TestPropertySource(properties = "secureedge.scheduling.enabled=false")
class AdminConfigIntegrationTest extends PostgresIntegrationTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    private LosJourney j;
    private String admin;
    private final String sfx = String.valueOf(System.nanoTime() % 100000);

    @Test
    void products() throws Exception {
        init();
        String code = "PL_TEST_" + sfx;
        String ok = product(code, "50000", "500000", 12, 60, "FIXED", "11.25", "NEAREST_RUPEE", "2027-01-01", null, false, null);
        JsonNode created = j.body(send(post("/api/v1/admin/products"), ok).andExpect(status().isCreated()));
        long id = created.at("/data/id").asLong();
        assertThat(created.at("/data/cardRate").decimalValue()).isEqualByComparingTo("11.25");
        // the list carries benchmark + spread, so an edit form can send them back unchanged
        JsonNode all = j.body(mvc.perform(get("/api/v1/admin/products").header("Authorization", admin)));
        JsonNode home = null;
        for (JsonNode p : all.at("/data")) {
            if ("HL_STANDARD".equals(p.path("code").asText())) {
                home = p;
            }
        }
        assertThat(home).isNotNull();
        assertThat(home.path("benchmark").asText()).isEqualTo("REPO");
        assertThat(home.path("spread").decimalValue()).isEqualByComparingTo("2.75");
        assertThat(created.at("/data/benchmark").isNull() || created.at("/data/benchmark").isMissingNode()).isTrue();

        expect(post("/api/v1/admin/products"), ok, "PRD-101"); // same code + start date
        expect(post("/api/v1/admin/products"), product(code + "X", "900000", "500000", 12, 60, "FIXED", "11", "NEAREST_RUPEE", "2027-01-01", null, false,
                null), "PRD-103");
        expect(post("/api/v1/admin/products"), product(code + "X", "50000", "500000", 72, 60, "FIXED", "11", "NEAREST_RUPEE", "2027-01-01", null, false,
                null), "PRD-104");
        expect(post("/api/v1/admin/products"), product(code + "X", "50000", "500000", 12, 60, "FIXED", "11", "ROUND_ODD", "2027-01-01", null, false, null),
                "PRD-105");
        expect(post("/api/v1/admin/products"), product(code + "X", "50000", "500000", 12, 60, "FIXED", "11", "NEAREST_RUPEE", "2027-01-01", "2026-12-31",
                false, null), "PRD-106");
        expect(post("/api/v1/admin/products"), product(code + "X", "50000", "500000", 12, 60, "FIXED", "11", "NEAREST_RUPEE", "2027-01-01", null, true, null),
                "PRD-107");
        expect(put("/api/v1/admin/products/" + id), product(code + "Z", "50000", "500000", 12, 60, "FIXED", "11.25", "NEAREST_RUPEE", "2027-01-01", null,
                false, null), "PRD-102");

        JsonNode updated = j.body(send(put("/api/v1/admin/products/" + id),
                product(code, "50000", "500000", 12, 60, "FIXED", "10.75", "NEAREST_RUPEE", "2027-01-01", null, false, null))
                .andExpect(status().isOk()));
        assertThat(updated.at("/data/cardRate").decimalValue()).isEqualByComparingTo("10.75");
        assertThat(j.body(mvc.perform(get("/api/v1/admin/products").header("Authorization", admin))).at("/data").toString()).contains(code);
        mvc.perform(post("/api/v1/admin/products").header("Authorization", j.login("maker")).contentType(JSON).content(ok))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("select count(*) from aud_audit_log where entity_type = 'CFG_LOAN_PRODUCT' and entity_id = ?",
                Long.class, id)).as("product changes audited").isPositive();
    }

    @Test
    void branchesAndMasters() throws Exception {
        init();
        String ro = "RO-T" + sfx;
        JsonNode r = j.body(send(post("/api/v1/admin/branches"), branch(ro, "RO", "HO001", null)).andExpect(status().isCreated()));
        long roId = r.at("/data/id").asLong();
        send(post("/api/v1/admin/branches"), branch("BR-T" + sfx, "BRANCH", ro, "SEDG0000123")).andExpect(status().isCreated());
        expect(post("/api/v1/admin/branches"), branch(ro, "RO", "HO001", null), "MST-101");
        expect(post("/api/v1/admin/branches"), branch("HO-T" + sfx, "HO", "HO001", null), "MST-104");
        expect(post("/api/v1/admin/branches"), branch("BR-U" + sfx, "BRANCH", "NOPE-" + sfx, null), "MST-105");
        expect(post("/api/v1/admin/branches"), branch("RO-U" + sfx, "RO", "PAT001", null), "MST-106");
        expect(put("/api/v1/admin/branches/" + roId), branch(ro, "BRANCH", "HO001", null), "MST-102");
        // a branch as its own parent is caught by the hierarchy rule (an RO must sit under HO)
        expect(put("/api/v1/admin/branches/" + roId), branch(ro, "RO", ro, null), "MST-106");
        send(put("/api/v1/admin/branches/" + roId), branch(ro, "RO", "HO001", null).replace("Test region", "Renamed region"))
                .andExpect(status().isOk());
        // the list returns "active"; an edit that leaves "active" out keeps the current value instead of deactivating
        String renamed = branch(ro, "RO", "HO001", null).replace("Test region", "Renamed region");
        String noActive = renamed.replace(",\"active\":true", "");
        assertThat(j.body(mvc.perform(get("/api/v1/admin/branches").header("Authorization", admin))).at("/data").toString())
                .contains("\"code\":\"" + ro + "\"").contains("\"active\":true");
        assertThat(j.body(send(put("/api/v1/admin/branches/" + roId), noActive).andExpect(status().isOk())).at("/data/active").asBoolean()).isTrue();
        send(put("/api/v1/admin/branches/" + roId), renamed.replace("\"active\":true", "\"active\":false")).andExpect(status().isOk());
        assertThat(j.body(send(put("/api/v1/admin/branches/" + roId), noActive).andExpect(status().isOk())).at("/data/active").asBoolean()).isFalse();
        send(put("/api/v1/admin/branches/" + roId), renamed).andExpect(status().isOk());
        send(post("/api/v1/admin/branches"), branch("BR-V" + sfx, "BRANCH", ro, "bad-ifsc")).andExpect(status().isBadRequest());

        String maker = j.login("maker");
        assertThat(j.body(mvc.perform(get("/api/v1/masters/branches").header("Authorization", maker))).at("/data").toString())
                .contains("Renamed region");
        assertThat(j.body(mvc.perform(get("/api/v1/masters/reason-cancellation").header("Authorization", maker))).at("/data").toString())
                .contains("STALE_DRAFT");
        assertThat(j.body(mvc.perform(get("/api/v1/masters/document_type").header("Authorization", maker))).at("/data").size()).isPositive();
        mvc.perform(get("/api/v1/masters/no_such_type").header("Authorization", maker)).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/admin/branches").header("Authorization", maker).contentType(JSON)
                .content(branch("X-" + sfx, "BRANCH", "RO-BIH", null))).andExpect(status().isForbidden());
    }

    @Test
    void policyRules() throws Exception {
        init();
        JsonNode cat = j.body(mvc.perform(get("/api/v1/admin/policy-rules").header("Authorization", admin)));
        assertThat(cat.at("/data/variables").size()).isPositive();
        String rule = "TEST_FOIR_" + sfx;
        expect(post("/api/v1/admin/policy-rules"), rule(rule, "foirPct > 55", "DEVIATION", null, null), "RUL-101");
        expect(post("/api/v1/admin/policy-rules"), rule(rule, "foirPct > 55", "HARD_REJECT", null, null), "RUL-102");
        expect(post("/api/v1/admin/policy-rules"), rule(rule, "T(java.lang.Runtime).getRuntime().exec('id')", "DEVIATION", 1, null), "RUL-103");
        expect(post("/api/v1/admin/policy-rules"), rule(rule, "foirPct > ", "DEVIATION", 1, null), "RUL-103");
        expect(post("/api/v1/admin/policy-rules"), rule(rule, "salaryPct > 55", "DEVIATION", 1, null), "RUL-103"); // unknown variable
        JsonNode v1 = j.body(send(post("/api/v1/admin/policy-rules"), rule(rule, "foirPct > 55", "DEVIATION", 1, null)).andExpect(status().isCreated()));
        JsonNode v2 = j.body(send(post("/api/v1/admin/policy-rules"), rule(rule, "foirPct > 60", "DEVIATION", 2, null)).andExpect(status().isCreated()));
        assertThat(v2.at("/data/version").asInt()).isEqualTo(v1.at("/data/version").asInt() + 1);
        mvc.perform(post("/api/v1/admin/policy-rules").header("Authorization", j.login("analyst")).contentType(JSON)
                .content(rule(rule, "foirPct > 50", "DEVIATION", 1, null))).andExpect(status().isForbidden());
    }

    @Test
    void users() throws Exception {
        init();
        long pat = jdbc.queryForObject("select id from mst_branch where code = 'PAT001'", Long.class);
        String uname = "usr" + sfx;
        assertThat(j.body(mvc.perform(get("/api/v1/admin/roles").header("Authorization", admin))).at("/data").toString()).contains("COLLECTION_AGENT");
        JsonNode u = j.body(send(post("/api/v1/admin/users"), user(uname, pat, "BRANCH_OFFICER", "Temp#Pass2026")).andExpect(status().isCreated()));
        long id = u.at("/data/id").asLong();
        expect(post("/api/v1/admin/users"), user(uname, pat, "BRANCH_OFFICER", "Temp#Pass2026"), "USR-101");
        expect(post("/api/v1/admin/users"), user(uname + "b", pat, "NOT_A_ROLE", "Temp#Pass2026"), "USR-102");
        expect(post("/api/v1/admin/users"), user(uname + "c", pat, "BRANCH_OFFICER", "short"), "USR-103");
        expect(post("/api/v1/admin/users"), user(uname + "d", -1L, "BRANCH_OFFICER", "Temp#Pass2026"), "USR-106");
        assertThat(j.body(mvc.perform(get("/api/v1/admin/users?q=" + uname).header("Authorization", admin))).at("/data/content/0/username").asText())
                .isEqualTo(uname);

        // password policy on change: wrong current, reuse of the current one
        String tmp = j.body(mvc.perform(post("/api/v1/auth/login").contentType(JSON)
                .content("{\"username\":\"" + uname + "\",\"password\":\"Temp#Pass2026\"}"))).at("/data/accessToken").asText();
        mvc.perform(post("/api/v1/auth/change-password").header("Authorization", "Bearer " + tmp).contentType(JSON)
                .content("{\"currentPassword\":\"Wrong#Pass2026\",\"newPassword\":\"Fresh#Pass2026\"}")).andExpect(jsonPath("$.code").value("USR-105"));
        mvc.perform(post("/api/v1/auth/change-password").header("Authorization", "Bearer " + tmp).contentType(JSON)
                .content("{\"currentPassword\":\"Temp#Pass2026\",\"newPassword\":\"Temp#Pass2026\"}")).andExpect(jsonPath("$.code").value("USR-104"));

        // deactivated users cannot sign in
        send(put("/api/v1/admin/users/" + id), """
                {"fullName":"Test officer","branchId":%d,"status":"INACTIVE","roles":["BRANCH_OFFICER"],"unlock":false}""".formatted(pat))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/login").contentType(JSON).content("{\"username\":\"" + uname + "\",\"password\":\"Temp#Pass2026\"}"))
                .andExpect(status().isUnauthorized());
        expect(put("/api/v1/admin/users/999999999"), """
                {"fullName":"Nobody","branchId":%d,"status":"ACTIVE","roles":["BRANCH_OFFICER"],"unlock":false}""".formatted(pat), "USR-404");
    }

    // ------------------------------------------------------------------ helpers

    private void init() throws Exception {
        j = new LosJourney(mvc, json);
        admin = j.login("admin");
    }

    private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req, String body) throws Exception {
        return mvc.perform(req.header("Authorization", admin).contentType(JSON).content(body));
    }

    private void expect(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req, String body, String code) throws Exception {
        send(req, body).andExpect(jsonPath("$.code").value(code));
    }

    private static String product(String code, String min, String max, int minT, int maxT, String type, String rate, String rounding,
            String from, String to, boolean secured, String ltv) {
        return """
                {"code":"%s","name":"Test product","category":"PERSONAL","secured":%s,"minAmount":%s,"maxAmount":%s,
                 "minTenureMonths":%d,"maxTenureMonths":%d,"interestType":"%s","interestMethod":"REDUCING","cardRate":%s,
                 "emiRounding":"%s","effectiveFrom":"%s","effectiveTo":%s,"active":true,"maxFoir":0.5,"maxLtv":%s}"""
                .formatted(code, secured, min, max, minT, maxT, type, rate, rounding, from, to == null ? "null" : "\"" + to + "\"",
                        ltv == null ? "null" : ltv);
    }

    private static String branch(String code, String type, String parent, String ifsc) {
        return """
                {"code":"%s","name":"Test region","ifsc":%s,"type":"%s","parentCode":"%s","active":true}"""
                .formatted(code, ifsc == null ? "null" : "\"" + ifsc + "\"", type, parent);
    }

    /** Effective 2099: stored and versioned, but never applied to other tests' applications (shared database). */
    private static String rule(String code, String expr, String severity, Integer level, String reason) {
        return """
                {"productCode":null,"ruleCode":"%s","description":"Test rule","expression":"%s","severity":"%s","level":%s,
                 "rejectReasonCode":%s,"effectiveFrom":"2099-01-01"}"""
                .formatted(code, expr.replace("'", "\\u0027"), severity, level, reason == null ? "null" : "\"" + reason + "\"");
    }

    private static String user(String name, long branchId, String role, String pw) {
        return """
                {"username":"%s","fullName":"Test officer","mobile":"9876501234","branchId":%d,"roles":["%s"],"temporaryPassword":"%s"}"""
                .formatted(name, branchId, role, pw);
    }
}
