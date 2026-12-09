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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Task 39: Aadhaar OTP eKYC on the mock adapter (OTP 123456; last four digits 0000 / 9999 / 1111 pick the outcome). */
@TestPropertySource(properties = "secureedge.kyc.aadhaar-otp.max-requests-per-day=6")
class AadhaarOtpIntegrationTest extends PostgresIntegrationTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test
    void otpFlowKeepsOnlyTheReferenceToken() throws Exception {
        String maker = token("maker");
        long id = createAndSubmit(maker);
        long applicant = primaryApplicantId(maker, id);
        String base = "/api/v1/los/applications/" + id + "/kyc";

        // guards: consent, checksum, the generic endpoint is not the way in
        String aadhaar = aadhaarEndingIn("345");
        send(base + "/aadhaar-otp/request", maker, req(applicant, aadhaar, false)).andExpect(jsonPath("$.code").value("KYC-110"));
        String typo = aadhaar.substring(0, 11) + (aadhaar.charAt(11) == '0' ? '1' : '0');
        send(base + "/aadhaar-otp/request", maker, req(applicant, typo, true)).andExpect(jsonPath("$.code").value("KYC-108"));
        send(base + "/aadhaar-otp/request", maker, "{\"applicantId\":" + applicant + ",\"aadhaarNumber\":\"12\",\"consent\":true}")
                .andExpect(status().isBadRequest());
        send(base + "/AADHAAR_OTP", maker, "{\"applicantId\":" + applicant + "}").andExpect(jsonPath("$.code").value("KYC-107"));
        mvc.perform(post(base + "/aadhaar-otp/request").header("Authorization", token("bcagent")).contentType(JSON)
                .content(req(applicant, aadhaar, true))).andExpect(status().isNotFound());

        // happy path: wrong OTP counts an attempt, the right one passes and keeps only the reference token
        JsonNode sent = data(send(base + "/aadhaar-otp/request", maker, req(applicant, aadhaar, true)).andExpect(status().isOk()));
        assertThat(sent.get("status").asText()).isEqualTo("OTP_SENT");
        long otpId = sent.get("otpRequestId").asLong();
        JsonNode wrong = data(send(base + "/aadhaar-otp/verify", maker, verify(otpId, "000000")));
        assertThat(wrong.at("/result/status").asText()).isEqualTo("OTP_INVALID");
        assertThat(wrong.at("/result/attemptsLeft").asInt()).isEqualTo(2);
        JsonNode ok = data(send(base + "/aadhaar-otp/verify", maker, verify(otpId, "123456")));
        assertThat(ok.at("/result/status").asText()).isEqualTo("PASSED");
        JsonNode check = checkRow(ok.get("summary"), "AADHAAR_OTP");
        assertThat(check.get("state").asText()).isEqualTo("PASSED");
        assertThat(check.at("/latest/matchScore").asInt()).isGreaterThanOrEqualTo(90);
        assertThat(jdbc.queryForObject("select vendor_ref from los_kyc_verification where check_type = 'AADHAAR_OTP' and applicant_id = ? "
                + "and outcome = 'PASSED'", String.class, applicant)).startsWith("AREF-");
        send(base + "/aadhaar-otp/verify", maker, verify(otpId, "123456")).andExpect(jsonPath("$.code").value("KYC-111"));

        // the Aadhaar number is nowhere: not in the API log, the audit log, or any KYC table
        assertThat(jdbc.queryForObject("select count(*) from int_api_log where request::text like ? or response::text like ?",
                Integer.class, "%" + aadhaar + "%", "%" + aadhaar + "%")).isZero();
        assertThat(jdbc.queryForObject("select count(*) from aud_audit_log where new_value::text like ?", Integer.class,
                "%" + aadhaar + "%")).isZero();
        assertThat(jdbc.queryForObject("select count(*) from los_kyc_verification where message like ? or name_returned like ?",
                Integer.class, "%" + aadhaar + "%", "%" + aadhaar + "%")).isZero();
        assertThat(jdbc.queryForObject("select count(*) from los_aadhaar_otp where otp_txn_ref like ?", Integer.class,
                "%" + aadhaar + "%")).isZero();
        assertThat(jdbc.queryForObject("select count(*) from int_api_log where endpoint like 'aadhaar/%' and reference_id like ?",
                Integer.class, "%/" + applicant + "/%")).isGreaterThanOrEqualTo(3);

        // three wrong OTPs lock the request, the check is FAILED
        long second = data(send(base + "/aadhaar-otp/request", maker, req(applicant, aadhaar, true))).get("otpRequestId").asLong();
        assertThat(jdbc.queryForObject("select status from los_aadhaar_otp where id = ?", String.class, otpId)).isEqualTo("VERIFIED");
        data(send(base + "/aadhaar-otp/verify", maker, verify(second, "111111")));
        data(send(base + "/aadhaar-otp/verify", maker, verify(second, "222222")));
        JsonNode locked = data(send(base + "/aadhaar-otp/verify", maker, verify(second, "333333")));
        assertThat(locked.at("/result/status").asText()).isEqualTo("LOCKED");
        send(base + "/aadhaar-otp/verify", maker, verify(second, "123456")).andExpect(jsonPath("$.code").value("KYC-111"));

        // an expired OTP is refused and marked
        long third = data(send(base + "/aadhaar-otp/request", maker, req(applicant, aadhaar, true))).get("otpRequestId").asLong();
        jdbc.update("update los_aadhaar_otp set expires_at = now() - interval '1 minute' where id = ?", third);
        assertThat(data(send(base + "/aadhaar-otp/verify", maker, verify(third, "123456"))).at("/result/status").asText()).isEqualTo("EXPIRED");

        // partial name -> REVIEW (an officer decides); not linked -> FAILED; UIDAI outage -> REVIEW
        String partial = aadhaarEndingIn("1111");
        long p = data(send(base + "/aadhaar-otp/request", maker, req(applicant, partial, true))).get("otpRequestId").asLong();
        assertThat(data(send(base + "/aadhaar-otp/verify", maker, verify(p, "123456"))).at("/result/status").asText()).isEqualTo("REVIEW");
        JsonNode none = data(send(base + "/aadhaar-otp/request", maker, req(applicant, aadhaarEndingIn("0000"), true)));
        assertThat(none.get("status").asText()).isEqualTo("FAILED");
        assertThat(none.has("otpRequestId")).isFalse();
        JsonNode down = data(send(base + "/aadhaar-otp/request", maker, req(applicant, aadhaarEndingIn("9999"), true)));
        assertThat(down.get("status").asText()).isEqualTo("REVIEW");

        // daily limit (6 requests so far, failed ones count)
        send(base + "/aadhaar-otp/request", maker, req(applicant, aadhaar, true))
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("KYC-109"));
    }

    // ---------------------------------------------------------------- helpers

    private static String req(long applicant, String aadhaar, boolean consent) {
        return "{\"applicantId\":" + applicant + ",\"aadhaarNumber\":\"" + aadhaar + "\",\"consent\":" + consent + "}";
    }

    private static String verify(long otpId, String otp) {
        return "{\"otpRequestId\":" + otpId + ",\"otp\":\"" + otp + "\"}";
    }

    /** A valid Aadhaar number whose last four digits are {@code last4} (3 digits chosen, the check digit must match). */
    private static String aadhaarEndingIn(String last4) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int i = 0; i < 10_000; i++) {
            String base = (2 + r.nextInt(8)) + String.format("%07d", r.nextInt(10_000_000)) + last4.substring(0, 3);
            String candidate = VerhoeffTest.withCheckDigit(base);
            if (candidate.endsWith(last4)) {
                return candidate;
            }
            if (last4.length() == 3) {
                return candidate;
            }
        }
        throw new IllegalStateException("no Aadhaar number ending " + last4);
    }

    private ResultActions send(String url, String token, String body) throws Exception {
        return mvc.perform(post(url).header("Authorization", token).contentType(JSON).content(body));
    }

    private JsonNode data(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString()).get("data");
    }

    private static JsonNode checkRow(JsonNode summary, String type) {
        for (JsonNode a : summary.get("applicants")) {
            for (JsonNode c : a.get("checks")) {
                if (type.equals(c.get("checkType").asText())) {
                    return c;
                }
            }
        }
        throw new AssertionError("no " + type);
    }

    private long primaryApplicantId(String token, long id) throws Exception {
        return json.readTree(mvc.perform(get("/api/v1/los/applications/" + id).header("Authorization", token)).andReturn()
                .getResponse().getContentAsString()).at("/data/applicants/0/id").asLong();
    }

    private long createAndSubmit(String token) throws Exception {
        String pan = "ABCDE" + String.format("%04d", ThreadLocalRandom.current().nextInt(3, 9000)) + "F";
        String body = """
                {"channel":"BRANCH","productCode":"PL_SALARIED","branchCode":"PAT001","requestedAmount":300000.00,
                 "tenureMonths":36,"purpose":"MEDICAL","primaryApplicant":{"name":"Asha Verma","dob":"1991-03-15",
                 "pan":"%s","mobile":"9812345678","employmentType":"SALARIED","monthlyIncome":65000.00,
                 "address":{"line1":"12 Gandhi Maidan Road","pincode":"800001"}}}""".formatted(pan);
        long id = json.readTree(mvc.perform(post("/api/v1/los/applications").header("Authorization", token).contentType(JSON)
                .content(body)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString())
                .at("/data/applicationId").asLong();
        mvc.perform(post("/api/v1/los/applications/" + id + "/submit").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("KYC_PENDING"));
        return id;
    }

    private String token(String user) throws Exception {
        String res = mvc.perform(post("/api/v1/auth/login").contentType(JSON)
                .content("{\"username\":\"" + user + "\",\"password\":\"Secure@123\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return "Bearer " + json.readTree(res).at("/data/accessToken").asText();
    }
}
