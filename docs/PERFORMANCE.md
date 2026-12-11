# EOD performance (Blueprint 14: 1 lakh loans within 2 hours)

## How to run

On a **dedicated, empty** database (the harness moves the business date):

```
TEST_DB_URL=jdbc:postgresql://<host>/lending_perf \
  mvn test -Dtest=EodPerformanceTest -DexcludedGroups=none -Dperf.loans=100000 -Dperf.agents=50
```

`EodPerformanceTest` (tag `perf`, excluded from normal builds):

1. creates one loan through the real LOS flow (application → KYC → credit → sanction → KFS / e-sign / mandate →
   disbursal through the CBS outbox);
2. clones it N times in bulk SQL - each clone with **its own borrower** so borrower-level jobs do real work - and
   adds `perf.agents` collection agents at the same branch;
3. runs three EOD days through the real `EodRunner` and writes `target/perf/eod-perf-report.md` with per-job timings:
   - **ordinary day** - accrual, DPD, classification, reminders, snapshot;
   - **due day** - every loan's EMI demand raised and presented by NACH (all loans share one due date: worst case);
   - **month-end with every loan overdue** - penal charges, 1 lakh collection cases allocated, provisioning, CIC file.

The business date is moved between the three days; the skipped days do not change the work measured.

## Results

100,001 loans, 100,001 borrowers, 52 collection agents (2 CPUs, PostgreSQL on the same machine), 0.16.0:

| EOD day | Time | Target |
|---|---:|---:|
| Ordinary day | **7.0 min** | 2 h |
| Due day - every loan's EMI raised and presented by NACH | **14.1 min** | 2 h |
| Month-end, every loan overdue - penal charges, 1 lakh collection cases, provisioning, CIC file | **15.7 min** | 2 h |

All jobs completed, 0 failed items. Per-job timings: `docs/perf/eod-perf-100k-2026-12-02.md`.
Before the fixes below the same month-end took 28.1 min (allocation 841 s), and borrower-level classification did not
finish within 10 minutes on the ordinary day.

## Findings fixed by this test (0.16)

| Finding | Effect at 1 lakh | Fix |
|---|---|---|
| No index on `lms_loan_account.customer_id` | Borrower-level classification scanned every loan per borrower: ~10^10 row reads; > 10 min and still running | Index; 74 s. `LookupIndexIntegrationTest` now fails the build for any unindexed lookup column (21 more indexed) |
| Collection allocation queried every agent's coverage and load **per case** | Grew with cases × agents (and the load count scanned all open cases): 841 s with 52 agents | Agent pool cached per minute, loads kept in memory during the run |

## Reading the numbers

- Measured on a **2-CPU, 7 GB sandbox with PostgreSQL on the same machine** - a pessimistic floor. A production
  database server alone usually has 8-16 cores and fast storage.
- EOD is single-node (advisory lock) and each item runs in its own transaction (Blueprint 13: one bad loan never
  stops the rest). Throughput is therefore bound by per-transaction round trips; the next lever, if ever needed, is
  parallel item processing per job (items are independent), not a different batch framework.
- API p95 < 500 ms (Blueprint 14): see "API load test" below. The first run is a local baseline; repeat it on the UAT server.


## API load test (task 46)

Scripts: `perf/gatling` (Gatling, see `perf/README.md`). Each virtual user signs in once, then 20% current user, 20% master list,
20% application list, 25% opens an application, 15% creates a draft application, with 0.3 to 1.2 s between requests. The build
fails when any request type has p95 of 500 ms or more, or more than 1% of requests fail.

First run (2026-12-10, 0.19.0 jar, 2-CPU sandbox, PostgreSQL and the load generator on the same machine, 50 users ramped over
15 s, 60 s of load, dev seed data):

| Result | Value |
|---|---:|
| Requests | 5,003 (0 failed) |
| Mean / p95 / p99 / max response | 12 / 22 / 245 / 696 ms |
| p95 per request type | current user 8 ms, master list 11 ms, application list 14 ms, open application 21 ms, create draft 51 ms |

This is a **light local baseline** (about 65 requests per second, small database), not the sign-off. Before go-live repeat it on
the UAT server with production-like data volume (1 lakh loans) and more users (`-Dusers=100 -DdurationSec=600`).

**Finding fixed by the first run:** several sign-ins of the same user at the same moment failed with 409 "Record was changed by
another user" (the versioned user row was updated by each login). Login bookkeeping now uses a direct update without the version
(`ConcurrentLoginIntegrationTest`).

## Security scan (OWASP ZAP)

`scripts/zap-scan.sh` and the manual workflow `security-scan` scan the OpenAPI document of a UAT server (see `perf/README.md`).
**Not run yet**: it needs Docker and a deployed UAT server; fix every WARN-level alert when it is. A manual check of the running
app found the security headers in place (nosniff, frame deny, CSP, no-store, no-referrer), actuator and Prometheus not public,
and CORS refusing an unknown origin. One gap was found and fixed: the API documentation (`/v3/api-docs`, Swagger UI) was served
to anyone in every profile although the docs said not in production; the new `application-prod.yml` turns it off
(`ProdProfileConfigTest`).
