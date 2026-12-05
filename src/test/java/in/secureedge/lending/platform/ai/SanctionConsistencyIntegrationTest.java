package in.secureedge.lending.platform.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.integration.client.sms.MockSmsAdapter;
import in.secureedge.lending.support.LosJourney;
import in.secureedge.lending.support.LosJourney.NewApp;
import in.secureedge.lending.support.PostgresIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Blueprint 16.2 #15 sanction consistency check before eSign, on real generated documents: OFF = unchanged flow;
 * AUTO passes for consistent documents and blocks a mismatch (with reasons); kill switch falls back to the manual flow.
 */
@TestPropertySource(properties = "secureedge.scheduling.enabled=false")
class SanctionConsistencyIntegrationTest extends PostgresIntegrationTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockSmsAdapter sms;

    @AfterEach
    void cleanUp() {
        jdbc.update("update cfg_ai_global set kill_switch = false where id = 1");
        jdbc.update("delete from cfg_ai_feature where feature_code = 'SANCTION_CONSISTENCY'");
    }

    @Test
    void consistencyCheckBeforeEsign() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        String maker = j.maker;
        String admin = j.login("admin");
        String admin2 = j.newUser("ADMIN", "HO001", jdbc.queryForObject("select id from mst_branch where code = 'HO001'", Long.class));

        long a1 = readyForEsign(j);
        long a2 = readyForEsign(j);
        long a3 = readyForEsign(j);

        // OFF (default): eSign proceeds, nothing is logged for the feature
        mvc.perform(post("/api/v1/los/applications/" + a1 + "/esign/initiate").header("Authorization", maker)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from ai_inference_log where feature_code = 'SANCTION_CONSISTENCY' and entity_id = ?",
                Long.class, a1)).isZero();

        // AUTO via maker-checker
        String today = jdbc.queryForObject("select business_date::text from bat_business_date where status in ('OPEN','EOD')", String.class);
        long ch = j.body(mvc.perform(post("/api/v1/admin/ai/features/SANCTION_CONSISTENCY/changes").header("Authorization", admin)
                .contentType(JSON).content("""
                        {"change":{"scopeType":"GLOBAL","scopeId":"*","mode":"AUTO","confidenceThreshold":0.99,"provider":"RULES",
                         "modelVersion":"rules-1","effectiveFrom":"%s"},"reason":"Block eSign on document mismatch (AI committee)"}"""
                        .formatted(today)))).at("/data/id").asLong();
        mvc.perform(post("/api/v1/admin/ai/changes/" + ch + "/approve").header("Authorization", admin2)).andExpect(status().isOk());

        // consistent real documents pass
        mvc.perform(post("/api/v1/los/applications/" + a2 + "/esign/initiate").header("Authorization", maker)).andExpect(status().isOk());
        JsonNode inf = j.body(mvc.perform(get("/api/v1/ai/inferences?entityType=LOS_APPLICATION&entityId=" + a2)
                .header("Authorization", maker))).at("/data/0");
        assertThat(inf.get("status").asText()).isEqualTo("APPLIED");
        assertThat(json.readTree(inf.get("output").asText()).path("consistent").asBoolean()).isTrue();
        assertThat(inf.get("reasons").asText()).contains("checks passed");

        // a KFS that does not match the sanction blocks eSign, with the reason
        jdbc.update("update los_kfs set net_disbursed = net_disbursed + 1000 where application_id = ?", a3);
        mvc.perform(post("/api/v1/los/applications/" + a3 + "/esign/initiate").header("Authorization", maker))
                .andExpect(jsonPath("$.code").value("DOCN-113"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("net disbursal")));
        assertThat(jdbc.queryForObject("select count(*) from aud_audit_log where entity_id = ? and action = 'ESIGN_BLOCKED_INCONSISTENT'",
                Long.class, a3)).isEqualTo(1L);

        // kill switch: AI off, manual checklist flow (eSign proceeds)
        mvc.perform(post("/api/v1/admin/ai/kill-switch").header("Authorization", admin).contentType(JSON)
                .content("{\"on\":true,\"reason\":\"Regulator instruction - drill\"}")).andExpect(status().isOk());
        mvc.perform(post("/api/v1/los/applications/" + a3 + "/esign/initiate").header("Authorization", maker)).andExpect(status().isOk());
    }

    private long readyForEsign(LosJourney j) throws Exception {
        long id = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), LosJourney.pan("4321"));
        j.toCreditAssessment(id);
        j.completeCredit(id);
        j.submitUnderwriting(id, "300000", 36);
        j.sanctionAndAcceptKfs(id, sms);
        return id;
    }
}
