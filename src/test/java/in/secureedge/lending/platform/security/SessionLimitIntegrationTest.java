package in.secureedge.lending.platform.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.support.PostgresIntegrationTest;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** Task 42: concurrent-login limit (2, oldest evicted) and the idle timeout (15 minutes), on PostgreSQL. */
@TestPropertySource(properties = "secureedge.security.session.max-concurrent=2")
class SessionLimitIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @org.junit.jupiter.api.BeforeEach
    void clean() {
        jdbc.update("update sec_session set revoked_at = now(), revoke_reason = 'TEST' where revoked_at is null");
    }

    record Login(String access, String refresh) {
        String bearer() {
            return "Bearer " + access;
        }
    }

    @Test
    void thirdLoginEvictsTheOldestAndOtherUsersAreNotAffected() throws Exception {
        Login first = login("maker");
        Login second = login("maker");
        Login analyst = login("analyst");
        me(first).andExpect(status().isOk());
        me(second).andExpect(status().isOk());

        Login third = login("maker"); // limit 2: the oldest (first) is ended
        me(first).andExpect(status().isUnauthorized());
        me(second).andExpect(status().isOk());
        me(third).andExpect(status().isOk());
        me(analyst).andExpect(status().isOk());
        refresh(first.refresh()).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("SEC-102"));
        assertThat(jdbc.queryForObject("select count(*) from aud_login_log where event = 'SESSION_EVICTED' and detail = ?",
                Long.class, "session " + sid(first))).isEqualTo(1L);
        assertThat(jdbc.queryForObject("select revoke_reason from sec_session where id = ?", String.class, sid(first)))
                .isEqualTo("EVICTED");

        // logout ends only the session of the token used
        mvc.perform(post("/api/v1/auth/logout").header("Authorization", second.bearer())).andExpect(status().isOk());
        me(second).andExpect(status().isUnauthorized());
        me(third).andExpect(status().isOk());
    }

    @Test
    void idleSessionEndsAndActivityKeepsItAlive() throws Exception {
        Login l = login("maker");
        // 14 minutes without a request is still fine and counts as activity again
        jdbc.update("update sec_session set last_activity_at = now() - interval '14 minutes' where id = ?", sid(l));
        me(l).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select last_activity_at > now() - interval '2 minutes' from sec_session where id = ?",
                Boolean.class, sid(l))).isTrue();

        // refresh also counts as activity and keeps the session
        jdbc.update("update sec_session set last_activity_at = now() - interval '14 minutes' where id = ?", sid(l));
        JsonNode refreshed = json.readTree(refresh(l.refresh()).andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .get("data");
        Login next = new Login(refreshed.get("accessToken").asText(), refreshed.get("refreshToken").asText());
        assertThat(sid(next)).isEqualTo(sid(l));
        me(next).andExpect(status().isOk());

        // 16 minutes idle: the access token and the refresh token are both refused, the session is ended once and audited
        jdbc.update("update sec_session set last_activity_at = now() - interval '16 minutes' where id = ?", sid(l));
        me(next).andExpect(status().isUnauthorized());
        me(next).andExpect(status().isUnauthorized());
        refresh(next.refresh()).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("SEC-102"));
        assertThat(jdbc.queryForObject("select revoke_reason from sec_session where id = ?", String.class, sid(l))).isEqualTo("IDLE");
        assertThat(jdbc.queryForObject("select count(*) from aud_login_log where event = 'SESSION_TIMEOUT' and detail = ?",
                Long.class, "session " + sid(l))).isEqualTo(1L);
        // logging in again is fine
        me(login("maker")).andExpect(status().isOk());
    }

    @Test
    void replayedRefreshTokenEndsTheSession() throws Exception {
        Login l = login("analyst");
        JsonNode r = json.readTree(refresh(l.refresh()).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("data");
        Login rotated = new Login(r.get("accessToken").asText(), r.get("refreshToken").asText());
        me(rotated).andExpect(status().isOk());
        refresh(l.refresh()).andExpect(status().isUnauthorized()); // the old one again: assume theft
        me(rotated).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("select revoke_reason from sec_session where id = ?", String.class, sid(l))).isEqualTo("REUSE");
    }

    // ------------------------------------------------------------------ helpers

    private org.springframework.test.web.servlet.ResultActions me(Login l) throws Exception {
        return mvc.perform(get("/api/v1/auth/me").header("Authorization", l.bearer()));
    }

    private org.springframework.test.web.servlet.ResultActions refresh(String token) throws Exception {
        return mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"" + token + "\"}"));
    }

    private Login login(String user) throws Exception {
        JsonNode d = json.readTree(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + user + "\",\"password\":\"Secure@123\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("data");
        return new Login(d.get("accessToken").asText(), d.get("refreshToken").asText());
    }

    /** The session id claim of the access token. */
    private long sid(Login l) throws Exception {
        String payload = new String(Base64.getUrlDecoder().decode(l.access().split("\\.")[1]));
        return json.readTree(payload).get("sid").asLong();
    }
}
