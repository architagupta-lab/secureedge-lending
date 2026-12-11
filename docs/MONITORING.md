# Monitoring (Blueprint 14.4, task 47)

Status: written and checked offline (all 48 queries parse, every metric name exists in a real scrape). **Not yet run on a real
monitoring server**: bring it up on UAT first and tune the thresholds with real traffic.

## Start

```
cd deploy
docker compose -f docker-compose.prod.yml -f monitoring/docker-compose.monitoring.yml --env-file .env up -d
```

Set `GRAFANA_ADMIN_PASSWORD` in `.env` (required) and fill the `CHANGE_ME` values in `monitoring/alertmanager/alertmanager.yml`
(mail relay and the ops mailbox). Grafana listens on `127.0.0.1:3000` only: use an SSH tunnel or add it to the proxy.
The add-on sets `MANAGEMENT_SERVER_PORT=9091` on the API: actuator then runs on a second port that is not published. Only
`/actuator/prometheus` is open there without a token; every other actuator path still needs `SYSTEM:MONITOR`.
The container health check and `deploy/scripts/verify.sh` use the same port variable.

## What is measured

| Area | Metrics |
|------|---------|
| API | `http_server_requests_seconds` (rate, errors, latency buckets with a 500 ms boundary), `secureedge_login_events_total{event}`, `secureedge_sessions_active` |
| EOD | `secureedge_eod_jobs`, `_jobs_failed`, `_items_failed`, `_running`, `_last_duration_seconds`, `_last_finished_timestamp_seconds` (latest business date) |
| Outbox | `secureedge_outbox_messages{status=PENDING\|FAILED}`, `secureedge_outbox_oldest_pending_age_seconds` |
| Integrations | `integration_call_seconds_*{system,status}`, `secureedge_circuit_breaker_state{name}` (0 closed, 1 open, 2 half-open); these appear after the first call |
| Platform | Hikari pool, JVM heap and GC, CPU |

The database-backed gauges refresh at most every 30 seconds with small queries (a failed refresh keeps the last values).

## Alerts (`monitoring/prometheus/alerts.yml`)

Critical: ApiDown, ApiHighErrorRate (5xx over 5%), DbConnectionPoolExhausted, CircuitBreakerOpen, EodJobFailed, EodRunningTooLong.
Warning: ApiSlow (p95 over 500 ms for 10 minutes), LoginFailureSpike, AccountsBeingLocked, HeapAlmostFull, IntegrationErrors
(over 20% per system), EodItemsFailed, EodNotRun (36 hours; tune if EOD does not run on holidays), OutboxFailedMessages, OutboxBacklog.

## Dashboard

"SecureEdge Lending - operations" is provisioned automatically (rows: API, EOD, outbox, integrations, database and JVM).

## Not covered

Central log collection, uptime checks from outside the network, and alert routing beyond one mailbox.
