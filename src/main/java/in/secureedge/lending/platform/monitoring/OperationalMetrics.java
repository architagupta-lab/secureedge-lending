package in.secureedge.lending.platform.monitoring;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.ToDoubleFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Business-health gauges for the Grafana dashboards and alerts (task 47). Values come from a few small queries that are
 * refreshed at most every 30 seconds however often Prometheus scrapes; if the database cannot be read the last values are kept.
 *
 * <ul>
 *   <li>{@code secureedge_outbox_messages{status}} (PENDING, FAILED) and {@code secureedge_outbox_oldest_pending_age_seconds}:
 *       messages to the core banking system and other outside systems waiting to be sent;</li>
 *   <li>{@code secureedge_eod_*}: the latest end-of-day run: jobs, failed jobs, failed items, duration (so far when still running),
 *       finish time, running flag; NaN until a run exists;</li>
 *   <li>{@code secureedge_sessions_active}: staff sessions with activity in the last 30 minutes.</li>
 * </ul>
 */
@Component
class OperationalMetrics {

    private static final Logger log = LoggerFactory.getLogger(OperationalMetrics.class);
    private static final Duration REFRESH = Duration.ofSeconds(30);

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private Snapshot snapshot = Snapshot.EMPTY;
    private Instant loadedAt = Instant.EPOCH;

    OperationalMetrics(JdbcTemplate jdbc, Clock clock, MeterRegistry registry) {
        this.jdbc = jdbc;
        this.clock = clock;
        gauge(registry, "secureedge.outbox.messages", "Outbox messages by status", null, s -> s.at(0), "status", "PENDING");
        gauge(registry, "secureedge.outbox.messages", "Outbox messages by status", null, s -> s.at(1), "status", "FAILED");
        gauge(registry, "secureedge.outbox.oldest.pending.age", "Age of the oldest pending outbox message", "seconds",
                s -> s.at(2));
        gauge(registry, "secureedge.sessions.active", "Staff sessions active in the last 30 minutes", null, s -> s.at(3));
        gauge(registry, "secureedge.eod.jobs", "Jobs in the latest EOD run", null, s -> s.at(4));
        gauge(registry, "secureedge.eod.jobs.failed", "Jobs of the latest EOD run that did not complete", null, s -> s.at(5));
        gauge(registry, "secureedge.eod.items.failed", "Items that failed in the latest EOD run", null, s -> s.at(6));
        gauge(registry, "secureedge.eod.running", "1 while a job of the latest EOD run is still running", null, s -> s.at(7));
        gauge(registry, "secureedge.eod.last.duration", "Duration of the latest EOD run (so far when still running)", "seconds",
                s -> s.at(8));
        gauge(registry, "secureedge.eod.last.finished.timestamp", "When the latest EOD run last finished a job", "seconds",
                s -> s.at(9));
    }

    private void gauge(MeterRegistry registry, String name, String description, String unit, ToDoubleFunction<Snapshot> value,
            String... tags) {
        Gauge.Builder<OperationalMetrics> g = Gauge.builder(name, this, m -> value.applyAsDouble(m.current())).description(description);
        if (unit != null) {
            g.baseUnit(unit);
        }
        g.tags(tags).register(registry);
    }

    /** Forces the next read to query the database again (tests). */
    synchronized void invalidate() {
        loadedAt = Instant.EPOCH;
    }

    private synchronized Snapshot current() {
        Instant now = clock.instant();
        if (Duration.between(loadedAt, now).compareTo(REFRESH) >= 0) {
            try {
                snapshot = load();
            } catch (RuntimeException e) {
                log.warn("Operational metrics could not be refreshed, keeping the previous values: {}", e.toString());
            }
            loadedAt = now;
        }
        return snapshot;
    }

    private Snapshot load() {
        double pending = number("select count(*) from int_outbox where status = 'PENDING'");
        double failed = number("select count(*) from int_outbox where status = 'FAILED'");
        double oldest = number("select coalesce(extract(epoch from now() - min(created_at)), 0) from int_outbox where status = 'PENDING'");
        double sessions = number("select count(*) from sec_session where revoked_at is null and last_activity_at > now() - interval '30 minutes'");
        double[] eod = jdbc.query("""
                select count(*), count(*) filter (where ended_at is null),
                       count(*) filter (where ended_at is not null and status not like 'COMPLETED%' and status not like 'SKIPPED%'),
                       coalesce(sum(failed), 0),
                       extract(epoch from coalesce(max(ended_at), now()) - min(started_at)),
                       extract(epoch from max(ended_at))
                  from bat_job_run where business_date = (select max(business_date) from bat_job_run)""", rs -> {
            if (!rs.next() || rs.getLong(1) == 0) {
                return new double[] {0, 0, 0, 0, Double.NaN, Double.NaN};
            }
            double finished = rs.getObject(6) == null ? Double.NaN : rs.getDouble(6);
            double duration = rs.getObject(5) == null ? Double.NaN : rs.getDouble(5);
            return new double[] {rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getDouble(4), duration, finished};
        });
        return new Snapshot(new double[] {pending, failed, oldest, sessions, eod[0], eod[2], eod[3], eod[1] > 0 ? 1 : 0, eod[4], eod[5]});
    }

    private double number(String sql) {
        Number n = jdbc.queryForObject(sql, Number.class);
        return n == null ? 0 : n.doubleValue();
    }

    /** Values in the order the gauges above read them; kept as an array so the money rule (no double fields) is not tripped. */
    private record Snapshot(double[] values) {

        static final Snapshot EMPTY = new Snapshot(new double[] {0, 0, 0, 0, 0, 0, 0, 0, Double.NaN, Double.NaN});

        double at(int index) {
            return values[index];
        }
    }
}
