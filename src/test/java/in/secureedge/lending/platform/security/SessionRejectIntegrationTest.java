package in.secureedge.lending.platform.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** Task 42: with {@code on-limit=reject} and one allowed login, a second login is refused until the first one ends. */
@TestPropertySource(properties = {"secureedge.security.session.max-concurrent=1", "secureedge.security.session.on-limit=reject"})
class SessionRejectIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    @org.junit.jupiter.api.BeforeEach
    void clean() {
        jdbc.update("update sec_session set revoked_at = now(), revoke_reason = 'TEST' where revoked_at is null");
    }

    @Test
    void secondLoginIsRefusedUntilTheFirstLogsOut() throws Exception {
        String first = login("bcagent");
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"bcagent\",\"password\":\"Secure@123\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SEC-104"));
        mvc.perform(post("/api/v1/auth/logout").header("Authorization", "Bearer " + first)).andExpect(status().isOk());
        login("bcagent");
    }

    private String login(String user) throws Exception {
        String res = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + user + "\",\"password\":\"Secure@123\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(res).at("/data/accessToken").asText();
    }
}
