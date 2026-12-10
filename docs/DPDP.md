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

## Not built yet (next)

* Retention / erasure job (rejected or withdrawn applications after the retention period).
* Personal data breach register (72-hour report to the Board, notice to affected customers).
* Log retention check (access and processing logs kept at least one year).
* Consent Manager integration.
