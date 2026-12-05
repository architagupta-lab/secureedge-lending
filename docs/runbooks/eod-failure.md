# Runbook: EOD failure

Blueprint 13.1 requires this runbook. Audience: operations on duty, with `BATCH:EOD_RUN`.

## How you find out

- **Alert:** SMS to `OPS_ALERT_MOBILES` and e-mail to `OPS_ALERT_EMAILS` with the business date, the job that
  stopped and its first error. The same text is logged at ERROR as `OPS ALERT [EOD failure ...]`.
- **Screen:** *End of day* page (or `GET /api/v1/admin/eod`) shows each job's status for the date.

## What the system has already done

1. Jobs run in Blueprint order; each loan / borrower is its own transaction, so one bad item never undoes others.
2. The run **stops at the first job with errors** - later jobs depend on earlier ones.
3. The business date **did not roll**. Jobs that completed are recorded and are **skipped on re-run**
   (restart is safe; every job is idempotent per date).
4. If the failure came **after** `EodPreCheckJob`, the day is **locked** (`bat_business_date.status = 'EOD'`):
   receipts, disbursals, reversals, restructures, NPA actions and refunds are refused with `BAT-102`, and the
   outbox (CBS postings) is paused. This keeps the books of a half-processed day consistent.

## Find the cause

```sql
-- which job, which items, what error
select j.job_name, j.status, j.processed, j.failed, e.item_id, e.message
from bat_job_run j left join bat_job_error e on e.job_run_id = j.id
where j.business_date = (select business_date from bat_business_date where status in ('OPEN','EOD'))
order by j.id, e.id;
```

| Stopped at | Usual cause | Action |
|---|---|---|
| `EodPreCheckJob` | a CBS payout (`CBS_DISBURSE`, `CBS_REFUND`) still `PENDING` in `int_outbox` | Wait for the retry (backoff 5 s × 2ⁿ, 5 attempts) or fix CBS connectivity. A message that gives up becomes `FAILED` (disbursal FAILED + ops task) and no longer blocks. Never mark a payout `DONE` by hand unless CBS confirms the credit. The day is **not** locked at this stage. |
| `InstallmentDueJob`, `InterestAccrualJob`, `DpdCalculationJob` | data problem on one loan (item id = loan id) | Fix the data through the application (or a reviewed SQL change), then re-run EOD. |
| `MandatePresentationJob` | sponsor-bank adapter down | Re-run when it is back; presentations are idempotent per instalment and attempt. |
| `AssetClassificationJob` | item id = **customer** id | As above. |
| `GlPostingJob` | CBS journal rejected / unreachable | Fix and re-run; the batch ref `GL-<date>` is idempotent at CBS. |
| `BureauReportingFileJob` | month-end CIC file failed | Re-run; the file appears under Reports → My files. |

## Re-run

*End of day* → **Run EOD** (or `POST /api/v1/admin/eod/run`). Completed jobs show `SKIPPED_ALREADY_DONE`.
Only one EOD can run at a time (`BAT-101` if another node is running it).

## Reopen the day (exception)

Use only when the fix itself needs a posting (for example a receipt that must exist before a re-run):

```
POST /api/v1/admin/eod/reopen   {"reason": "<what and why, ticket number>"}
```

The reason (min 10 characters) is audited (`aud_audit_log`, entity `EOD`, action `DAY_REOPENED`). Re-running EOD
locks the day again after the pre-check. Do not leave a day reopened overnight.

## Never

- Never update `bat_business_date` by hand to roll the date - skipped jobs would never run for that day.
- Never delete `bat_job_run` rows of completed jobs - they would run twice (accrual, charges, demands).

## After recovery

Confirm the integrity checks in `DEPLOYMENT.md` (ledger vs GL, unbalanced journals = 0) and note the incident.
