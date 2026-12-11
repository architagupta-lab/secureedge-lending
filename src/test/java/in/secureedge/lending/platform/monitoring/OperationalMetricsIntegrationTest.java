package in.secureedge.lending.platform.monitoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import in.secureedge.lending.support.PostgresIntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** Task 47: the operational gauges read the outbox, EOD and session tables; metrics endpoints stay protected on the API port. */
class OperationalMetricsIntegrationTest extends PostgresIntegrationTest {

    @Autowired MeterRegistry registry;
    @Autowired OperationalMetrics metrics;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;

    @AfterEach
    void cleanUp() {
        jdbc.update("delete from int_outbox where event_type = 'METRICS_TEST'");
        metrics.invalidate();
    }

    @Test
    void outboxGaugesCountPendingAndFailedAndAgeTheOldest() {
        double pendingBefore = gauge("secureedge.outbox.messages", "status", "PENDING");
        double failedBefore = gauge("secureedge.outbox.messages", "status", "FAILED");
        jdbc.update("insert into int_outbox (aggregate_type, aggregate_id, event_type, payload, status, attempts, next_attempt_at, created_at) "
                + "values ('TEST', 1, 'METRICS_TEST', '{}', 'PENDING', 0, now(), now() - interval '2 hours')");
        jdbc.update("insert into int_outbox (aggregate_type, aggregate_id, event_type, payload, status, attempts, next_attempt_at, created_at) "
                + "values ('TEST', 2, 'METRICS_TEST', '{}', 'FAILED', 5, now(), now())");
        metrics.invalidate();

        assertThat(gauge("secureedge.outbox.messages", "status", "PENDING")).isEqualTo(pendingBefore + 1);
        assertThat(gauge("secureedge.outbox.messages", "status", "FAILED")).isEqualTo(failedBefore + 1);
        assertThat(gauge("secureedge.outbox.oldest.pending.age")).isGreaterThanOrEqualTo(7200);
    }

    @Test
    void eodAndSessionGaugesAreRegistered() {
        metrics.invalidate();
        for (String name : new String[] {"secureedge.eod.jobs", "secureedge.eod.jobs.failed", "secureedge.eod.items.failed",
                "secureedge.eod.running", "secureedge.eod.last.duration", "secureedge.eod.last.finished.timestamp",
                "secureedge.sessions.active"}) {
            assertThat(registry.find(name).gauge()).as(name).isNotNull();
        }
        assertThat(gauge("secureedge.eod.jobs.failed")).isGreaterThanOrEqualTo(0);
        assertThat(gauge("secureedge.sessions.active")).isGreaterThanOrEqualTo(0);
    }

    @Test
    void prometheusEndpointNeedsATokenOnTheApiPort() throws Exception {
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/env")).andExpect(status().isUnauthorized());
    }

    private double gauge(String name, String... tags) {
        return registry.get(name).tags(tags).gauge().value();
    }
}
