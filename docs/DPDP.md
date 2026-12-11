# DPDP (Digital Personal Data Protection Act 2023, DPDP Rules 2025)

Module: `platform/privacy`. Permissions: `PRIVACY:VIEW`, `PRIVACY:CONSENT`, `PRIVACY:REQUEST`, `PRIVACY:DECIDE`,
`PRIVACY:NOTICE_ADMIN`. Every action is audited (`entity_type = 'PRIVACY'`).

> Requirements to be confirmed by the bank's compliance team / DPO: the notice text, purposes, request due date and
> retention periods. What is built follows the Act and Rules as published; it is not legal advice.

## 1. Privacy notice

* `GET /api/v1/privacy/notice?language=en|hi` - the notice in effect (shown or printed for the customer).
* `POST /api/v1/admin/privacy/notices` - publish a new version (English, optional Hindi, effective date). Old versions
  stay. Version 1 is a **draft** (`placeholder = true`): replace it with the bank's approved notice before go-live.
* `POST /api/v1/customers/{id}/privacy/notice-ack` - record that the customer was given the notice (mode OTP /
  SIGNED_FORM / DIGITAL, reference, application). `noticeDue` in the customer view is true when a newer version exists.

## 2. Consent register

Purposes (`prv_purpose`): `KYC_VERIFICATION` (needed for the loan, not withdrawable while it runs), `BUREAU_PULL`,
`AI_PROCESSING`, `WHATSAPP`, `MARKETING`.

* `POST /api/v1/customers/{id}/consents` - record a consent. Needs a notice acknowledged first (PRV-105;
  `secureedge.privacy.require-notice-before-consent`).
* `POST /api/v1/customers/{id}/consents/{consentId}/withdraw` - withdraw (reason required). Rows are never deleted.
* `GET /api/v1/customers/{id}/privacy` - notice status, state per purpose, consent history, data requests.

Effects (event `ConsentChangedEvent`):

| Purpose | Given | Withdrawn |
|---|---|---|
| `BUREAU_PULL` | the bureau consent captured in credit assessment is also written here | bureau pull blocked (CRD-109) until a new consent |
| `AI_PROCESSING` | AI consent on (voice / WhatsApp bot, reminder orchestration) | AI consent off |
| `WHATSAPP` | WhatsApp opt-in | WhatsApp opt-out |
| `MARKETING` | non-mandatory e-mails allowed | non-mandatory e-mails stopped |

## 3. Data principal requests

* `POST /api/v1/customers/{id}/privacy-requests` - log `ACCESS`, `CORRECTION`, `ERASURE`, `GRIEVANCE` or `NOMINATION`
  (channel, details). Number `DPR/<year>/<n>`, due date = received + `secureedge.privacy.request-due-days` (default 30).
* `GET /api/v1/privacy-requests?overdue=true|false` - open requests, oldest due first. A daily ops e-mail lists overdue ones.
* `POST /api/v1/privacy-requests/{id}/data-summary` (ACCESS) - PDF summary: personal details (identifiers masked), loan
  applications, loan accounts, consents, and **who the data was shared with** (derived from the checks actually run:
  Verify Edge, credit bureau, CKYC, Aadhaar, eSign, NACH, CBS, SMS / e-mail). `GET` the same path downloads it.
* `POST /api/v1/privacy-requests/{id}/decision` - `COMPLETED` / `REJECTED` with the reply to the customer. Not by the
  officer who logged it (PRV-109); an access request needs its summary first.

Correction and erasure are carried out in the owning screens (customer master, documents) and recorded here. Records
the law requires to be kept (RBI KYC and loan records) are not erased while the retention period runs: the reply says so.

## 4. Retention and erasure

Each module that keeps personal data says until when it must keep it (`PersonalDataHolder`). For lending
(`LendingPersonalData`):

| Data | Kept until | Setting (env) |
|---|---|---|
| Application in progress, loan not closed | always (business open) | - |
| Rejected / cancelled / expired application | last status change + 5 years | `RETENTION_UNSUCCESSFUL_DAYS` (1825) |
| Disbursed application and loan | loan closure date + 8 years | `RETENTION_CLOSED_LOAN_DAYS` (2920) |

Both periods are defaults to be confirmed by compliance (RBI KYC / record-keeping).

* `GET /api/v1/customers/{id}/privacy/retention` - each module's date, whether the customer can be erased now.
* Daily job (`secureedge.privacy.retention.cron`, 02:30; `PRIVACY_RETENTION_ENABLED`) erases every customer whose
  retention is over everywhere and who has no other open data request; ops get a summary. Manual run:
  `POST /api/v1/admin/privacy/retention/run` (`PRIVACY:ERASE`).
* An **ERASURE** request is completed (`PRIVACY:ERASE`) by erasing now, or refused with PRV-110 and the date the data
  must be kept until - the officer then rejects it with that reply.
* Erasure: applicant name, employer, names / account numbers returned by KYC checks, the raw bureau report and summary,
  the application's files (blobs deleted, rows marked ERASED), then the customer master (name, DOB, PAN, mobile, e-mail,
  CKYC no., street address). Kept: amounts, statuses, dates, the audit trail, notice / consent records and the record
  of erasure (`prv_erasure`).

## 5. Personal data breaches

* `POST /api/v1/privacy/breaches` (`PRIVACY:BREACH`) - record a breach; ops are alerted at once; the detailed report to
  the Data Protection Board is due 72 hours after discovery (`reportDueAt`). Hourly check: alert when due within
  24 hours or overdue.
* `.../{id}/affected` (customer ids), `.../{id}/update` (likely impact, measures, estimate),
  `.../{id}/notify-customers` (e-mail; customers without e-mail counted for a letter / call),
  `.../{id}/board-intimation` (first intimation reference), `.../{id}/board-report` (PDF: description, nature,
  extent, timing, location, impact, measures, contact; `GET` downloads it), `.../{id}/close` (not by the recorder).

## 6. Log retention

* Audit trail and login log are append-only (no update / delete for the application's DB user).
* Integration-log rows younger than 365 days cannot be deleted (DB trigger); consent, notice, erasure and breach records
  cannot be deleted by the application's DB user.
* `secureedge.privacy.log-retention-days` cannot be set below 365 (the application does not start).
* `GET /api/v1/privacy/log-retention` - rows, oldest entry and rows older than a year per log table.

## Not built (needs the bank)

* Consent Manager integration (once the bank chooses a registered Consent Manager).
* Online customer self-service for these requests (with the online channel).
