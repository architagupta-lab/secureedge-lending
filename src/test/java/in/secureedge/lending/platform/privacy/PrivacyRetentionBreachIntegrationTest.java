package in.secureedge.lending.platform.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.integration.client.email.MockEmailAdapter;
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

/** DPDP part 2: erasure after retention (and refusal while data must be kept), breach register, log retention. */
@TestPropertySource(properties = {"secureedge.scheduling.enabled=false",
        "secureedge.privacy.retention.unsuccessful-application-days=0"})
class PrivacyRetentionBreachIntegrationTest extends PostgresIntegrationTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockEmailAdapter mail;

    private ResultActions send(MockHttpServletRequestBuilder req, String token, String body) throws Exception {
        return mvc.perform(req.header("Authorization", token).contentType(JSON).content(body));
    }

    private long customerOf(long app) {
        return jdbc.queryForObject("select customer_id from los_applicant where application_id = ? and role = 'PRIMARY'", Long.class,
                app);
    }

    private long erasureRequest(LosJourney j, long customer) throws Exception {
        return j.body(send(post("/api/v1/customers/" + customer + "/privacy-requests"), j.maker,
                "{\"type\":\"ERASURE\",\"channel\":\"LETTER\",\"details\":\"Please delete my data\"}")
                .andExpect(status().isCreated())).at("/data/id").asLong();
    }

    @Test
    void erasureAfterRetentionAndRefusalWhileOpen() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        String ops = j.login("ops");

        // still in progress: the data must be kept
        long open = j.create(new NewApp("PL_SALARIED", "300000", 36, "5432", "1990-01-01", "70000"), LosJourney.pan("5432"));
        long openCustomer = customerOf(open);
        long r1 = erasureRequest(j, openCustomer);
        send(post("/api/v1/privacy-requests/" + r1 + "/decision"), ops,
                "{\"decision\":\"COMPLETED\",\"resolution\":\"Erased all personal data\"}")
                .andExpect(jsonPath("$.code").value("PRV-110"));
        JsonNode view = j.body(mvc.perform(get("/api/v1/customers/" + openCustomer + "/privacy/retention").header("Authorization", ops)));
        assertThat(view.at("/data/eligible").asBoolean()).isFalse();
        send(post("/api/v1/privacy-requests/" + r1 + "/decision"), ops,
                "{\"decision\":\"REJECTED\",\"resolution\":\"Application is in progress; data kept as required by law\"}")
                .andExpect(status().isOk());

        // rejected application, retention (0 days in this test) over: erased on request
        long app = j.create(new NewApp("PL_SALARIED", "300000", 36, "5433", "1990-01-01", "70000"), LosJourney.pan("5433"));
        long customer = customerOf(app);
        mvc.perform(post("/api/v1/los/applications/" + app + "/submit").header("Authorization", j.maker)).andExpect(status().isOk());
        send(post("/api/v1/los/applications/" + app + "/kyc/reject"), j.analyst, "{\"reasonCode\":\"KYC_FAILED\",\"remarks\":\"x\"}")
                .andExpect(status().isOk());
        for (int i = 0; i < 80 && jdbc.queryForObject("select count(*) from doc_document where owner_id = ? and doc_type = "
                + "'REJECTION_LETTER'", Long.class, app) == 0; i++) {
            Thread.sleep(150);
        }
        long letter = jdbc.queryForObject("select id from doc_document where owner_id = ? and doc_type = 'REJECTION_LETTER'",
                Long.class, app);
        Thread.sleep(20);
        assertThat(j.body(mvc.perform(get("/api/v1/customers/" + customer + "/privacy/retention").header("Authorization", ops)))
                .at("/data/eligible").asBoolean()).isTrue();
        long r2 = erasureRequest(j, customer);
        String bm = j.login("bm");
        send(post("/api/v1/privacy-requests/" + r2 + "/decision"), bm,
                "{\"decision\":\"COMPLETED\",\"resolution\":\"Erased all personal data\"}").andExpect(status().isForbidden());
        send(post("/api/v1/privacy-requests/" + r2 + "/decision"), ops,
                "{\"decision\":\"COMPLETED\",\"resolution\":\"Personal data erased after the retention period\"}")
                .andExpect(status().isOk());

        assertThat(jdbc.queryForMap("select name, pan_hash, mobile, dob from cus_customer where id = ?", customer))
                .containsEntry("name", "ERASED").containsEntry("pan_hash", null).containsEntry("mobile", null)
                .containsEntry("dob", null);
        assertThat(jdbc.queryForObject("select display_name from los_applicant where application_id = ?", String.class, app))
                .isEqualTo("ERASED");
        assertThat(jdbc.queryForObject("select status from doc_document where id = ?", String.class, letter)).isEqualTo("ERASED");
        mvc.perform(get("/api/v1/los/applications/" + app + "/documents/" + letter + "/download").header("Authorization", j.maker))
                .andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("select trigger from prv_erasure where customer_id = ?", String.class, customer))
                .isEqualTo("REQUEST");
        assertThat(j.body(mvc.perform(get("/api/v1/customers/" + customer + "/privacy/retention").header("Authorization", ops)))
                .at("/data/erased").asBoolean()).isTrue();
        // consent / notice / request records stay
        assertThat(jdbc.queryForObject("select status from prv_request where id = ?", String.class, r2)).isEqualTo("COMPLETED");
    }

    @Test
    void breachIsReportedWithin72HoursAndCustomersAreTold() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        String ops = j.login("ops");
        String admin = j.login("admin");
        long app = j.create(new NewApp("PL_SALARIED", "300000", 36, "5434", "1990-01-01", "70000"), LosJourney.pan("5434"));
        long customer = customerOf(app);
        String to = "breach" + customer + "@example.com";
        jdbc.update("update cus_customer set email = ? where id = ?", to, customer);

        String breach = """
                {"title":"Laptop with exported report stolen","description":"A branch laptop with a CSV export was stolen",
                 "nature":"LOSS","dataCategories":"Name, mobile, loan number","location":"Patna branch",
                 "contactPerson":"DPO, dpo@example.com, 1800-000-0000"}""";
        send(post("/api/v1/privacy/breaches"), j.maker, breach).andExpect(status().isForbidden());
        JsonNode b = j.body(send(post("/api/v1/privacy/breaches"), ops, breach).andExpect(status().isCreated()));
        long id = b.at("/data/id").asLong();
        assertThat(b.at("/data/breachNo").asText()).startsWith("PDB/");
        assertThat(b.at("/data/status").asText()).isEqualTo("OPEN");
        String base = "/api/v1/privacy/breaches/" + id;

        send(post(base + "/affected"), ops, "{\"customerIds\":[" + customer + "]}").andExpect(status().isOk());
        send(post(base + "/board-report"), ops, "{\"reference\":\"DPB-1\"}").andExpect(jsonPath("$.code").value("PRV-121"));
        send(post(base + "/update"), ops, "{\"likelyImpact\":\"Phishing calls\",\"mitigation\":\"Device wiped remotely; "
                + "customers warned\",\"estimatedAffected\":1}").andExpect(status().isOk());
        b = j.body(mvc.perform(post(base + "/notify-customers").header("Authorization", ops)).andExpect(status().isOk()));
        assertThat(b.at("/data/customersNotified").asInt()).isEqualTo(1);
        assertThat(mail.lastMail(to)).contains("an incident involving your personal data").contains("Phishing calls");

        send(post(base + "/board-intimation"), ops, "{\"reference\":\"DPB-INT-7\"}").andExpect(status().isOk());
        b = j.body(send(post(base + "/board-report"), ops, "{\"reference\":\"DPB-REP-7\"}").andExpect(status().isOk()));
        assertThat(b.at("/data/status").asText()).isEqualTo("REPORTED");
        byte[] pdf = mvc.perform(get(base + "/board-report").header("Authorization", ops)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(pdf, 0, 5, java.nio.charset.StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");

        send(post(base + "/close"), ops, "{\"notes\":\"Closed after review by DPO\"}").andExpect(status().isForbidden());
        b = j.body(send(post(base + "/close"), admin, "{\"notes\":\"Closed after review by DPO\"}").andExpect(status().isOk()));
        assertThat(b.at("/data/status").asText()).isEqualTo("CLOSED");
    }

    @Test
    void logsAreKeptForAYear() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        JsonNode logs = j.body(mvc.perform(get("/api/v1/privacy/log-retention").header("Authorization", j.login("ops"))));
        assertThat(logs.at("/data").size()).isEqualTo(4);
        jdbc.update("""
                insert into int_api_log (system, endpoint, reference_id, attempt, outcome, latency_ms, at)
                values ('TEST', 'x', 'LOGTEST', 1, 'OK', 1, now())""");
        assertThatThrownBy(() -> jdbc.update("delete from int_api_log where reference_id = 'LOGTEST'"))
                .hasMessageContaining("at least one year");
    }
}
