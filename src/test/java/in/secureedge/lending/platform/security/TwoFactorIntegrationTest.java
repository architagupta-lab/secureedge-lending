package in.secureedge.lending.platform.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.integration.client.sms.MockSmsAdapter;
import in.secureedge.lending.support.PostgresIntegrationTest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Task 42: SMS OTP as the second login step, for branch officers only (the mock SMS gateway holds the last message). */
@TestPropertySource(properties = {"secureedge.security.two-factor.enabled=true", "secureedge.security.two-factor.roles=BRANCH_OFFICER",
        "secureedge.security.two-factor.max-attempts=3", "secureedge.security.two-factor.max-resends=1"})
class TwoFactorIntegrationTest extends PostgresIntegrationTest {

    private static final String MOBILE = "9812345678";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockSmsAdapter sms;

    @BeforeEach
    void setUp() {
        jdbc.update("update sec_user set mobile = ? where lower(username) = 'maker'", MOBILE);
        jdbc.update("update sec_login_challenge set status = 'USED' where status = 'PENDING'");
    }

    @Test
    void passwordThenOtpStartsTheSession() throws Exception {
        JsonNode step1 = login("maker");
        assertThat(step1.get("twoFactorRequired").asBoolean()).isTrue();
        assertThat(step1.hasNonNull("accessToken")).isFalse();
        assertThat(step1.get("maskedMobile").asText()).endsWith("5678").doesNotContain("98123");
        assertThat(step1.get("otpExpiresIn").asLong()).isEqualTo(300);
        String challenge = step1.get("challengeToken").asText();
        String otp = lastOtp();

        // nothing is stored in the clear
        assertThat(jdbc.queryForObject("select count(*) from sec_login_challenge where token_hash = ? or otp_hash like ?", Long.class,
                challenge, "%" + otp + "%")).isZero();

        // wrong OTP counts, the right one starts the session
        verify(challenge, "000000".equals(otp) ? "111111" : "000000").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SEC-107")).andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("2 attempt")));
        JsonNode session = data(verify(challenge, otp).andExpect(status().isOk()));
        assertThat(session.get("twoFactorRequired").asBoolean()).isFalse();
        String access = session.get("accessToken").asText();
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + access)).andExpect(status().isOk());
        // the same challenge cannot be used twice
        verify(challenge, otp).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("SEC-105"));
        assertThat(jdbc.queryForObject("select count(*) from aud_login_log where event in ('TWO_FACTOR_SENT','TWO_FACTOR_FAILED') "
                + "and at > now() - interval '1 minute'", Long.class)).isGreaterThanOrEqualTo(2L);
    }

    @Test
    void threeWrongCodesLockTheLoginAndResendReplacesTheCode() throws Exception {
        String challenge = login("maker").get("challengeToken").asText();
        String first = lastOtp();
        String wrong = "000000".equals(first) ? "111111" : "000000";
        verify(challenge, wrong).andExpect(jsonPath("$.code").value("SEC-107"));
        verify(challenge, wrong).andExpect(jsonPath("$.code").value("SEC-107"));
        verify(challenge, wrong).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("SEC-108"));
        verify(challenge, first).andExpect(jsonPath("$.code").value("SEC-108")); // even the right one: log in again
        resend(challenge).andExpect(jsonPath("$.code").value("SEC-108"));

        // resend: a new code, the old one no longer works, a second resend is refused (max 1)
        String c2 = login("maker").get("challengeToken").asText();
        String old = lastOtp();
        JsonNode again = data(resend(c2).andExpect(status().isOk()));
        assertThat(again.get("twoFactorRequired").asBoolean()).isTrue();
        assertThat(again.get("challengeToken").asText()).isEqualTo(c2);
        String fresh = lastOtp();
        resend(c2).andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("SEC-109"));
        if (!old.equals(fresh)) {
            verify(c2, old).andExpect(jsonPath("$.code").value("SEC-107"));
        }
        verify(c2, fresh).andExpect(status().isOk());

        // an expired code is refused
        String c3 = login("maker").get("challengeToken").asText();
        String otp3 = lastOtp();
        jdbc.update("update sec_login_challenge set expires_at = now() - interval '1 minute' where status = 'PENDING'");
        verify(c3, otp3).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("SEC-105"));
        verify("not-a-real-token", "123456").andExpect(jsonPath("$.code").value("SEC-105"));
    }

    @Test
    void onlyConfiguredRolesAreAskedAndAUserWithoutMobileIsStopped() throws Exception {
        // the analyst is not a branch officer: plain login
        JsonNode analyst = login("analyst");
        assertThat(analyst.get("twoFactorRequired").asBoolean()).isFalse();
        assertThat(analyst.get("accessToken").asText()).isNotBlank();

        // a branch officer without a registered mobile cannot log in while 2FA applies, and gets no session
        jdbc.update("update sec_user set mobile = null where lower(username) = 'maker'");
        long before = jdbc.queryForObject("select count(*) from sec_session", Long.class);
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"maker\",\"password\":\"Secure@123\"}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("SEC-106"));
        assertThat(jdbc.queryForObject("select count(*) from sec_session", Long.class)).isEqualTo(before);
    }

    // ------------------------------------------------------------------ helpers

    private JsonNode login(String user) throws Exception {
        return data(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + user + "\",\"password\":\"Secure@123\"}")).andExpect(status().isOk()));
    }

    private ResultActions verify(String challenge, String otp) throws Exception {
        return mvc.perform(post("/api/v1/auth/2fa/verify").contentType(MediaType.APPLICATION_JSON)
                .content("{\"challengeToken\":\"" + challenge + "\",\"otp\":\"" + otp + "\"}"));
    }

    private ResultActions resend(String challenge) throws Exception {
        return mvc.perform(post("/api/v1/auth/2fa/resend").contentType(MediaType.APPLICATION_JSON)
                .content("{\"challengeToken\":\"" + challenge + "\"}"));
    }

    private String lastOtp() {
        Matcher m = Pattern.compile("code is (\\d{6})").matcher(sms.lastMessage(MOBILE));
        assertThat(m.find()).isTrue();
        return m.group(1);
    }

    private JsonNode data(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString()).get("data");
    }
}
