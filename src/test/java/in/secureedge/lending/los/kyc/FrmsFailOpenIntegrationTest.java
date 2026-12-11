package in.secureedge.lending.los.kyc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.support.PostgresIntegrationTest;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Task 41: with {@code secureedge.kyc.frms.failure-mode=open} an FRMS outage passes the check but says it was not screened. */
@TestPropertySource(properties = "secureedge.kyc.frms.failure-mode=open")
class FrmsFailOpenIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    void outagePassesButIsMarkedNotScreenedWhileAHardHitStillFails() throws Exception {
        String maker = token("maker");
        JsonNode s = awaitFrms(maker, create(maker, "9812348888"), "PASSED");
        assertThat(frms(s).at("/latest/message").asText()).startsWith("Not screened").contains("fail-open");
        assertThat(frms(s).at("/latest/providerStatus").asText()).isEqualTo("ERROR");
        // a hard hit is never affected by the setting
        awaitFrms(maker, create(maker, "9812346666"), "FAILED");
    }

    private JsonNode awaitFrms(String token, long id, String state) throws Exception {
        JsonNode s = null;
        for (int i = 0; i < 50; i++) {
            s = body(mvc.perform(get("/api/v1/los/applications/" + id + "/kyc").header("Authorization", token)).andExpect(status().isOk()));
            if (state.equals(frms(s).get("state").asText())) {
                return s;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("FRMS never reached " + state + ": " + s);
    }

    private static JsonNode frms(JsonNode summary) {
        for (JsonNode c : summary.at("/data/applicants/0/checks")) {
            if ("FRMS".equals(c.get("checkType").asText())) {
                return c;
            }
        }
        throw new AssertionError("No FRMS check");
    }

    private long create(String token, String mobile) throws Exception {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        StringBuilder pan = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            pan.append((char) ('A' + r.nextInt(26)));
        }
        pan.append(String.format("%04d", r.nextInt(2, 9000))).append((char) ('A' + r.nextInt(26)));
        String req = """
                {"channel":"BRANCH","productCode":"PL_SALARIED","branchCode":"PAT001","requestedAmount":300000.00,
                 "tenureMonths":36,"purpose":"MEDICAL","primaryApplicant":{"name":"Asha Verma","dob":"1991-03-15",
                 "pan":"%s","mobile":"%s","employmentType":"SALARIED","monthlyIncome":65000.00,
                 "address":{"line1":"12 Gandhi Maidan Road","pincode":"800001"}}}""".formatted(pan, mobile);
        long id = body(mvc.perform(post("/api/v1/los/applications").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content(req))
                .andExpect(status().isCreated())).at("/data/applicationId").asLong();
        mvc.perform(post("/api/v1/los/applications/" + id + "/submit").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("KYC_PENDING"));
        return id;
    }

    private JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private String token(String user) throws Exception {
        String res = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + user + "\",\"password\":\"Secure@123\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return "Bearer " + json.readTree(res).at("/data/accessToken").asText();
    }
}
