package in.secureedge.lending.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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

/** Task 37: role queue, atomic claim, release, supervisor reassign, and what /tasks/my shows. */
@TestPropertySource(properties = "secureedge.scheduling.enabled=false")
class TaskQueueIntegrationTest extends PostgresIntegrationTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired in.secureedge.lending.platform.workflow.api.MakerCheckerApi makerChecker;

    @Test
    void roleQueueClaimReleaseReassign() throws Exception {
        var j = new LosJourney(mvc, json);
        long branch = jdbc.queryForObject("select id from mst_branch where code = 'PAT001'", Long.class);
        String ops = j.login("ops");
        long opsId = jdbc.queryForObject("select id from sec_user where username = 'ops'", Long.class);
        String ops2 = j.newUser("OPERATIONS", "PAT001", branch);
        long ops2Id = jdbc.queryForObject("select max(id) from sec_user", Long.class);
        String accounts = j.login("accounts");
        long accountsId = jdbc.queryForObject("select id from sec_user where username = 'accounts'", Long.class);
        String admin = j.login("admin");

        long t1 = task("TQ-1", "OPERATIONS", branch);
        long t2 = task("TQ-2", "OPERATIONS", branch);
        long other = task("TQ-3", "CREDIT_ANALYST", branch);

        // queue by role: own role only, supervisors (TASK:VIEW_ALL) any role
        JsonNode q = j.body(mvc.perform(get("/api/v1/tasks/queue?role=OPERATIONS").header("Authorization", ops)).andExpect(status().isOk()));
        assertThat(ids(q)).contains(t1, t2).doesNotContain(other);
        mvc.perform(get("/api/v1/tasks/queue?role=CREDIT_ANALYST").header("Authorization", ops))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("TSK-101"));
        assertThat(ids(j.body(mvc.perform(get("/api/v1/tasks/queue?role=CREDIT_ANALYST").header("Authorization", admin))))).contains(other);
        mvc.perform(get("/api/v1/tasks/queue?role=OPERATIONS&assigned=BOGUS").header("Authorization", ops)).andExpect(jsonPath("$.code").value("TSK-100"));

        // claim: first wins, second is told it is taken; a user without the role cannot see or claim it
        JsonNode c = j.body(mvc.perform(post("/api/v1/tasks/" + t1 + "/claim").header("Authorization", ops)).andExpect(status().isOk()));
        assertThat(c.at("/data/assignedUser").asLong()).isEqualTo(opsId);
        assertThat(c.at("/data/claimedByMe").asBoolean()).isTrue();
        mvc.perform(post("/api/v1/tasks/" + t1 + "/claim").header("Authorization", ops)).andExpect(status().isOk()); // idempotent
        mvc.perform(post("/api/v1/tasks/" + t1 + "/claim").header("Authorization", ops2))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TSK-103"));
        mvc.perform(post("/api/v1/tasks/" + t1 + "/claim").header("Authorization", accounts))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("TSK-404"));

        // a claimed task leaves everyone else's inbox and the UNASSIGNED view
        assertThat(ids(j.body(mvc.perform(get("/api/v1/tasks/my").header("Authorization", ops))))).contains(t1, t2);
        assertThat(ids(j.body(mvc.perform(get("/api/v1/tasks/my").header("Authorization", ops2))))).doesNotContain(t1).contains(t2);
        assertThat(ids(j.body(mvc.perform(get("/api/v1/tasks/queue?role=OPERATIONS&assigned=UNASSIGNED").header("Authorization", ops2)))))
                .doesNotContain(t1).contains(t2);
        assertThat(ids(j.body(mvc.perform(get("/api/v1/tasks/queue?role=OPERATIONS&assigned=MINE").header("Authorization", ops))))).containsExactly(t1);

        // only the assignee (or a supervisor) can release
        mvc.perform(post("/api/v1/tasks/" + t1 + "/release").header("Authorization", ops2))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("TSK-105"));
        assertThat(j.body(mvc.perform(post("/api/v1/tasks/" + t1 + "/release").header("Authorization", ops)).andExpect(status().isOk()))
                .at("/data/assignedUser").asLong(0)).isZero();
        mvc.perform(post("/api/v1/tasks/" + t1 + "/claim").header("Authorization", ops2)).andExpect(status().isOk());

        // supervisor reassigns to a user who holds the role; not to one who does not; non-supervisors cannot
        mvc.perform(post("/api/v1/tasks/" + t1 + "/reassign").header("Authorization", ops).contentType(JSON)
                .content("{\"userId\":" + opsId + ",\"reason\":\"taking it back\"}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/tasks/" + t1 + "/reassign").header("Authorization", admin).contentType(JSON)
                .content("{\"userId\":" + accountsId + ",\"reason\":\"wrong role on purpose\"}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("TSK-106"));
        JsonNode moved = j.body(mvc.perform(post("/api/v1/tasks/" + t1 + "/reassign").header("Authorization", admin).contentType(JSON)
                .content("{\"userId\":" + opsId + ",\"reason\":\"ops2 is on leave\"}")).andExpect(status().isOk()));
        assertThat(moved.at("/data/assignedUser").asLong()).isEqualTo(opsId);
        assertThat(j.body(mvc.perform(post("/api/v1/tasks/" + t1 + "/release").header("Authorization", admin)).andExpect(status().isOk()))
                .at("/data/assignedUser").asLong(0)).as("a supervisor can release anyone's task").isZero();

        // a finished task cannot be claimed
        jdbc.update("update wf_task set status = 'DONE' where id = ?", t2);
        mvc.perform(post("/api/v1/tasks/" + t2 + "/claim").header("Authorization", ops)).andExpect(jsonPath("$.code").value("TSK-102"));

        // everything that moved is in the audit log
        assertThat(jdbc.queryForObject("select count(*) from aud_audit_log where entity_type = 'WF_TASK' and entity_id = ? "
                + "and action in ('CLAIMED', 'RELEASED', 'REASSIGNED')", Integer.class, t1)).isGreaterThanOrEqualTo(5);
        assertThat(ops2Id).isNotEqualTo(opsId);
    }

    @Test
    void centralMakerCheckerRuleRefusesAndAuditsSelfApproval() {
        makerChecker.requireDifferentUser(1L, 2L, "TST-1", "fine"); // different people: nothing happens
        int before = jdbc.queryForObject("select count(*) from aud_audit_log where entity_type = 'MAKER_CHECKER'", Integer.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> makerChecker.requireDifferentUser(7L, 7L, "TST-2", "same person"))
                .isInstanceOf(in.secureedge.lending.platform.common.exception.AccessDeniedBusinessException.class)
                .hasMessage("same person");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> makerChecker.requireDifferentUser(7L, 7L, "TST-3", "same person",
                org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY))
                .isInstanceOf(in.secureedge.lending.platform.common.exception.BusinessException.class)
                .extracting(e -> ((in.secureedge.lending.platform.common.exception.BusinessException) e).getStatus())
                .isEqualTo(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(jdbc.queryForObject("select count(*) from aud_audit_log where entity_type = 'MAKER_CHECKER'", Integer.class))
                .as("both refusals are audited").isEqualTo(before + 2);
    }

    private long task(String ref, String role, long branch) {
        return jdbc.queryForObject("insert into wf_task (entity_type, entity_id, reference, stage, assigned_role, branch_id, status, due_at) "
                + "values ('TEST', ?, ?, 'TEST_STAGE', ?, ?, 'OPEN', now() + interval '2 days') returning id", Long.class,
                System.nanoTime() % 1000000000L, ref, role, branch);
    }

    private static java.util.List<Long> ids(JsonNode body) {
        var out = new java.util.ArrayList<Long>();
        body.at("/data").forEach(n -> out.add(n.get("id").asLong()));
        return out;
    }
}
