# Changelog

## Unreleased
### Added
- DPDP part 2 (docs/DPDP.md): retention and erasure - every module states until when it must keep a customer's data
  (lending: rejected applications + 5 years, closed loans + 8 years, configurable); a daily job and ERASURE requests erase
  documents, KYC / bureau data and anonymise the customer master once retention is over (refused with the date otherwise).
  Personal data breach register with 72-hour Board report deadline, hourly deadline alerts, customer e-mail notice and the
  Board report PDF. Log retention: integration logs undeletable for a year (DB trigger), consent / breach records
  undeletable, `log-retention-days` at least 365. Migration `V202612201400`.
- DPDP (`platform/privacy`, docs/DPDP.md): versioned privacy notice (en / hi, draft v1 to be replaced by the bank's text) with
  acknowledgement; consent register per purpose (KYC, bureau, AI, WhatsApp, marketing) with withdrawal - the bureau consent
  from credit assessment is written to it, a withdrawn bureau consent blocks the pull (CRD-109), AI / WhatsApp / marketing
  switches follow it; data principal requests (access, correction, erasure, grievance, nomination) with due date, daily
  overdue alert, data summary PDF (what is held, shared with whom) and maker-checker closure. Migration `V202612201300`.
- LOS completion: the customer is told of every credit decision - on rejection a letter PDF with the main reason (reason
  master, never internal remarks), grievance officer and RBI Ombudsman route is stored on the application and e-mailed, with
  SMS `APPLICATION_REJECTED` (English / Hindi); on (re-)sanction SMS `SANCTION_ISSUED` and an e-mail with the sanction letter
  and KFS. Customer-declared obligations (`POST /credit/obligations`) counted in FOIR. Document checklist rows by employment
  type (`?employmentType=` on the checklist admin API; most specific row wins). Migrations `V202612201100`, `V202612201200`.
- Document storage on S3 (`DOCUMENT_STORAGE_MODE=s3`): `S3StorageAdapter` for AWS S3 or any S3-compatible store. Blobs are
  encrypted in the application before upload (same AES-256-GCM PII key and keys as the filesystem adapter), the bucket is
  checked at start-up, and `S3_FALLBACK_TO_DIRECTORY` reads documents not yet copied from the old directory. Default stays
  `filesystem`. Guide: docs/integrations/S3_STORAGE.md.
- Cheque OCR on the real Verify Edge API: `POST /execute/document-ocr/cheque` (multipart `cheque_image`), both response
  shapes (documented and live). Uploads are JPEG / PNG / WEBP up to 5 MB; a PDF is refused with KYC-118 before any (billed)
  call. Contract in docs/integrations/VERIFY_EDGE.md.
- Task 41 - Cheque OCR and FRMS screening (Blueprint 4.1, 11), FRMS on a mock until the vendor API is confirmed:
  - Cheque OCR: `IdentityVerificationPort.ocrCheque` (Verify Edge) with mock and HTTP adapters. New check `CHEQUE_OCR`:
    `POST /api/v1/los/applications/{id}/kyc/cheque-ocr` (multipart: applicantId + file, max 5 MB). The image is sent to the vendor and not stored or logged; the account
- N6 - year-end interest certificates (Blueprint 13.1b): `InterestCertificateJob` (EOD order 120) stores an interest certificate PDF in
  the documents of every loan that paid interest in the financial year, closed loans included. It runs on the EOD of 31 March or the
  first EOD of April if that one was missed, and skips loans that already have the certificate. Nothing is sent to the customer.
- Task 47 - monitoring (Blueprint 14.4): metrics for the outbox (pending, failed, oldest age), EOD (failed jobs and items, running,
  duration, last finished), active sessions and login events; histogram buckets and a 500 ms SLO for API latency. Optional
  management port (`MANAGEMENT_SERVER_PORT`) where only `/actuator/prometheus` is open without a token. `deploy/monitoring`
  holds a Docker Compose add-on with Prometheus, Alertmanager (mail) and Grafana, 15 alert rules and one dashboard
  (API, EOD, outbox, integrations and circuit breakers, database, JVM). The container health check and `verify.sh` follow the
  management port. Written and query-checked; not yet run on a real monitoring server. See docs/MONITORING.md.
- Task 46 - API load test and security scan (Blueprint 14.1 / 14.4):
  - `perf/gatling`: Gatling load test of the staff API (sign in, current user, master list, application list, open and create an
    application) that fails when p95 is 500 ms or more for any request type or more than 1% of requests fail. First local run:
    5,003 requests, p95 22 ms, 0 failures (see docs/PERFORMANCE.md; repeat on UAT with production-like data).
  - `scripts/zap-scan.sh` and the manual workflow `security-scan` run an OWASP ZAP API scan against a UAT server (refuses to run
    without `ZAP_TARGET_IS_TEST=yes`). Written, not yet run.
  - Fixed, found by these checks: (1) several sign-ins of one user at the same moment failed with 409 (the versioned user row);
    (2) `/v3/api-docs` and Swagger UI were served in every profile - new `application-prod.yml` turns them off.
- Task 45 - circuit breaker on calls to outside systems (Blueprint 7.4 rule 13):
  - New `ExternalCallGuard` (Resilience4j) in the integration module. After repeated failures (default: 50% of the last 20 calls, at
    least 10 calls) calls to that system are refused at once for 30 s, then a few trial calls decide whether it closes again.
    Only transport failures count (timeouts, connection errors, 5xx, 429); answers like "PAN not found" or "invalid IFSC" do not.
  - Applied to the real adapters: Verify Edge (one breaker per API, so a paused PAN Plus falls back to UTI PAN immediately instead of
    waiting for time-outs; the existing retry stays), SMTP e-mail (fails fast, the dispatcher re-queues) and ClamAV (fails closed).
    A refused call is written to `int_api_log` as ERROR "Circuit open". State changes are logged and exposed as the metric
    `secureedge_circuit_breaker_state{name}` (0 closed, 1 open, 2 half-open).
  - Settings: `secureedge.integration.circuit-breaker.*` (env `CIRCUIT_BREAKER_ENABLED`, default on). Mock adapters are not guarded.
- Task 44 - role on audit rows and audit retention (Blueprint 12.2):
  - `aud_audit_log.role` (migration `V202612191400`) is stored on every audit record: the acting user's role codes (sorted, comma
    separated), `SYSTEM` for jobs and events with no signed-in user, `UNKNOWN` for a user with no role. Existing rows were filled from
    the roles each user holds at migration time. The audit API (`AuditEntryDto`) and the AUDIT_ACTIVITY report now show the role.
  - Retention: `secureedge.audit.retention.years` (env `AUDIT_RETENTION_YEARS`, default 10; below 8 the application will not start).
    A monthly archive job (`AuditArchiveService`, 02:30 IST on the 1st) copies rows older than `archive-after-months` (default 24)
    to `AUDIT_ARCHIVE_DIR` as gzip NDJSON with a SHA-256 file and a row in `aud_archive_run`; it never deletes. Rows past the
    retention period are removed only by a DBA with `deploy/db/audit-purge.sql`, which touches only rows already archived.
- Task 43 - secret scanning in CI (Blueprint 12.1h):
  - New CI job `secret-scan` (`.github/workflows/ci.yml`) runs gitleaks over the full git history on every push and pull request and
    fails the build on a finding. The binary is pinned (8.24.2) and its checksum verified; rules are the gitleaks defaults plus
    `.gitleaks.toml` (only `target/` is allowlisted; add reviewed false positives there with a reason).
  - OWASP dependency check was already in CI and needs only the `NVD_API_KEY` repository secret (see docs/CONFIGURATION.md).
- Task 42 - concurrent-login limit and 15-minute idle timeout for staff (Blueprint 12.1):
  - Every login now creates a server-side session (`sec_session`, migration `V202612191200`); the access token carries its id (`sid`)
    and is only accepted while the session is active, so logout, eviction and the idle timeout take effect at once, not when the
    15-minute token expires. Tokens issued before this release carry no session and stop working (users log in again).
  - Concurrent logins: `secureedge.security.session.max-concurrent` (env `MAX_CONCURRENT_SESSIONS`, default 1, 0 = no limit) and
    `on-limit` (env `SESSION_ON_LIMIT`): `evict-oldest` (default: a new login ends the oldest session) or `reject` (the new login
    gets 409 SEC-104 until another session ends).
  - Idle timeout: `secureedge.security.session.idle-timeout` (default 15m). Any request, and a token refresh, counts as activity
    (written at most every 30 s). A session idle for longer is ended; its access and refresh tokens are refused (401 / SEC-102) and
    a `SESSION_TIMEOUT` line goes to the login log (`SESSION_EVICTED` when the limit ends a session).
  - Logout now ends only the session of the token used (it used to end all of the user's refresh tokens); a password change ends all
    sessions and starts a new one.
  - Fix: replaying an already-rotated refresh token was meant to revoke the user's sessions, but the revocation rolled back with the
    rejected request. It now ends the session of that token and sticks; a token revoked because its session ended is just refused.
  - 2FA for staff (SMS OTP, off by default, `TWO_FACTOR_ENABLED=true` / `secureedge.security.two-factor.enabled`; migration
    `V202612191300`): after the right password `POST /auth/login` returns `twoFactorRequired: true` with a `challengeToken`, the masked
    mobile and the OTP lifetime (no tokens yet); the OTP goes by SMS (`SmsPort`) to the user's registered mobile. `POST /auth/2fa/verify`
    (`challengeToken`, `otp`) then starts the session and returns the usual login response; `POST /auth/2fa/resend` sends a new code
    (max 3, `max-resends`). OTP valid 5 min, 3 wrong codes lock the login (`max-attempts`), the challenge and the OTP are stored as
    hashes only and the OTP is never logged. `roles` limits it to some role codes (empty = all staff). A user without a registered
    mobile cannot log in while it applies to them (SEC-106): fill in the mobile numbers before switching it on. The frontend must
    handle `twoFactorRequired`. Error codes SEC-105 to SEC-109; login log events TWO_FACTOR_SENT / FAILED / LOCKED.
    It is the app's own second factor: if the bank chooses an IdP that does 2FA (Keycloak / bank IdP), only the login entry point changes,
    and TOTP can be added later as another factor.
- Task 41 - Cheque OCR and FRMS screening (Blueprint 4.1, 11), on mocks until the vendor APIs are confirmed:
  - Cheque OCR: `IdentityVerificationPort.ocrCheque` (Verify Edge; the HTTP path `/cheque/ocr` and field names are ASSUMED like the
    rest of that contract) with mock and HTTP adapters. New check `CHEQUE_OCR`: `POST /api/v1/los/applications/{id}/kyc/cheque-ocr`
    (multipart: applicantId + file, JPEG / PNG / PDF, max 5 MB). The image is sent to the vendor and not stored or logged; the account
    (encrypted) and IFSC read are kept, the holder name is scored like the other checks. A read without a usable account or IFSC goes to review.
  - FRMS: `FrmsPort` with `MockFrmsAdapter` (mobile ending 6666 hard hit, 7777 alert, 8888 outage) and `UnconfiguredFrmsAdapter`
    (`secureedge.integration.frms.mode=none`). New check `FRMS`, run automatically after submission (`secureedge.kyc.frms.auto-screen`).
    CLEAR passes, ALERT goes to an officer, a hard hit fails and cannot be overridden. FRMS giving no answer follows
    `secureedge.kyc.frms.failure-mode`: `closed` (default) = officer review, `open` = pass, marked "Not screened". An alert or hard hit
    holds KYC completion even though FRMS is not a required check (add it to `cfg_kyc_requirement` to require a clear screening).
  - Migration `V202612191100` (`CHEQUE_OCR`, `FRMS` allowed in `los_kyc_verification`). Error codes KYC-117, KYC-118.
- Task 40 - CKYC search and download (Central KYC Registry, CERSAI), on a mock until the bank has CERSAI access:
  - `CkycPort` (search by PAN + date of birth, request download OTP, download) with `MockCkycAdapter` (PAN digits 0000 not
    found, 9999 outage, 1111 partial name, 2222 other person, 3333 date of birth differs; download OTP 123456) and
    `UnconfiguredCkycAdapter` (`secureedge.integration.ckyc.mode=none`: CKYC goes to officer review).
  - New check `CKYC` (not required by default): runs automatically for every applicant with a PAN on submission
    (`secureedge.kyc.ckyc.auto-search`) and on demand via the usual run-check API. A hit is kept in `los_ckyc_record` (JPA).
  - Download with the customer's consent and the registry's OTP: `POST .../kyc/ckyc/download/request`, `.../download/verify`
    (3 wrong OTPs lock it; search again for a fresh hit). The record is stored encrypted; the CKYC number is linked to the
    customer (`cus_customer.ckyc_no`, unique). A number already on another customer, or a different date of birth / name,
    adds a REVIEW result for the officer. `GET .../kyc/ckyc[/{recordId}]` to view; `POST .../kyc/ckyc/{recordId}/use-address`
    copies the CKYC address to the customer (PERMANENT or CURRENT, task 38 rules apply).
  - Migration `V202612191000`; it also adds the index on `los_aadhaar_otp.application_id` missing from `V202612190900`.
    Upload of new customers to CKYC is not part of this task.
- Task 39 - Aadhaar OTP eKYC (Blueprint 4.1, 11), on a mock until the bank has its KUA/ASA licence:
  - `AadhaarPort` (request OTP / verify OTP) with `MockAadhaarAdapter` (OTP 123456; last four digits 0000 not linked,
    9999 outage, 1111 partial name, 2222 other person) and `UnconfiguredAadhaarAdapter` (`secureedge.integration.aadhaar.mode=none`:
    every call is "not configured", KYC falls back to the manual check). A real adapter replaces the mock when the licence arrives.
  - New check `AADHAAR_OTP` (not required by default; add it in `cfg_kyc_requirement` per product) with its own two-step
    flow: `POST /api/v1/los/applications/{id}/kyc/aadhaar-otp/request` (applicant, Aadhaar number, customer consent) and
    `.../verify` (OTP request id, OTP). The Aadhaar number is checked (12 digits, Verhoeff), sent to the port and forgotten: only
    the vendor's OTP transaction id (while pending) and, on success, the vendor's reference token (`vendor_ref`) are kept.
    It is not in the API log, audit log or any table. Name is scored like the other checks (pass / review / fail); a
    date-of-birth difference sends it to review. 3 wrong OTPs lock the request (check FAILED), the OTP lives 10 minutes, 5 OTP
    requests per applicant per day (`secureedge.kyc.aadhaar-otp.*`). Vendor outage = REVIEW, so an officer can verify manually.
  - Migration `V202612190900` (`los_aadhaar_otp`, `AADHAAR_OTP` allowed in `los_kyc_verification`). KYC officer override
    now also goes through the central `MakerCheckerApi` (it was missed in task 37).
- Task 38 - pincode / IFSC masters, customer addresses, remaining unique numbers (JPA entities throughout):
  - `mst_pincode` (city, district, state, serviceable, negative area) with lookup / search for staff and admin
    maintenance (`ADMIN_MASTERS:MANAGE`). The negative-area flag changes only through `mst_pincode_change`: one admin
    requests, a different admin approves or rejects (own maker-checker - the workflow module already depends on masters).
  - `mst_ifsc` (RBI IFSC directory) with lookup / search and admin maintenance. Penny drop, the IFSC KYC check and
    branch setup now require an active IFSC from the master (`secureedge.masters.ifsc-validation=FORMAT` relaxes this to
    a format check until the RBI file is loaded).
  - `cus_address` (CURRENT / PERMANENT / OFFICE, street lines encrypted, city / state from the pincode master, one
    communication address): `GET/PUT /api/v1/customers/{id}/addresses[/{type}]`, `POST .../{type}/communication`
    (`CUSTOMER:ADDRESS_UPDATE`, permission 160). The application's `primaryApplicant.address` (and co-applicant address)
    is saved as the CURRENT address; submit requires one (LOS-114); negative-area / non-serviceable pincodes are turned
    away (LOS-115 / LOS-116). Addresses are locked between sanction and disbursal (ADDR-104). The borrower's address is
    printed on the sanction letter, KFS (English and Hindi), agreement, DP note and NOC.
  - Unique indexes: customer CKYC number and CBS CIF, staff e-mail, loan CBS account and UMRN, successful disbursal /
    refund UTR. Dev seed has a few demo pincode / IFSC rows only.
- Task 37 - role task queue and one central maker-checker check:
  - `GET /api/v1/tasks/queue?role=&assigned=ALL|UNASSIGNED|MINE`: open tasks of a role (own roles; a supervisor with
    `TASK:VIEW_ALL` can see any role), inside the data scope and approver level. `POST /tasks/{id}/claim` is atomic (one
    person wins, the other gets TSK-103), `/release` by the assignee or a supervisor, `/reassign` (`TASK:REASSIGN`) to an
    active user who holds the role, the level and the branch. `/tasks/my` no longer shows tasks claimed by someone else.
    Claim, release and reassign are audited (`WF_TASK`). Migration `V202612181900` (wf_task.claimed_at, permissions 151-152).
  - `MakerCheckerApi.requireDifferentUser` is now the only place the "maker cannot approve" rule is written. The ten
    modules that each compared user ids themselves (config change, receipt reversal, waiver, manual charge, due-date
    change, NPA action, benchmark rate, pre-disbursal release, AI switch, conversation scripts) call it, with the same
    error codes and statuses as before. Every refused self-approval is also written to the audit log
    (`MAKER_CHECKER` / `SELF_APPROVAL_REFUSED`), which survives the rollback of the refused request.
- Task 36 - DP note, schedule of charges, bank legal text, Hindi KFS and Hindi SMS:
  - At sanction the document set now also has a demand promissory note (`dp_note`) and the product's schedule of charges
    (`schedule_of_charges`, from the task 32 charge master). eSign sends one pack (agreement + DP note + schedule,
    stored as `ESIGN_PACK`); pre-disbursal has a new `DP_NOTE` check (sets generated before task 36 must be regenerated).
  - Bank legal clauses (`cfg_legal_clause`, JPA) printed in the agreement (clauses 7+) and the DP note, changed through
    config maker-checker (type `LEGAL_CLAUSE`): `GET/PUT/DELETE /api/v1/admin/legal-clauses/{documentType}/{language}/{clauseNo}`
    (`ADMIN_LEGAL:VIEW` / `UPDATE`). Seeded text is marked PLACEHOLDER and the documents show DRAFT until the legal team's
    wording is approved.
  - Customer language (`los_language_preference`, JPA): `GET/PUT /api/v1/los/applications/{id}/language` (`LOS_LANGUAGE:SET`).
    Hindi adds a Hindi KFS (`KFS_LOCAL`, `kfs_hi`) beside the English master and sends the KFS OTP from
    `sms_hi.properties` (own DLT ids). Changing language before KFS acceptance regenerates the set; after it, LANG-102.
  - PDF: OpenHTMLtoPDF moved to the maintained `io.github.openhtmltopdf` 1.2.4 (PDFBox 3; `PDDocument.load` ->
    `Loader.loadPDF`). Hindi pages are laid out by the Java2D renderer and drawn as vector outlines (pdfbox-graphics2d),
    because PDF text engines break Devanagari conjuncts; the Hindi PDF is not text-searchable. Noto Sans Devanagari (OFL)
    bundled in `resources/fonts`.
  - Migration `V202612181800` (permissions 148-150); it also adds the index on `rpt_regulatory_return_run.request_id`
    missing from `V202612181600`.
- Task 35 - backdated transactions recompute (Blueprint 5.4c): a receipt posted with a past value date, or an approved
  receipt reversal, now re-derives what the nightly jobs would have computed since that date, in the same transaction as
  the posting (`lms/recompute` module, `RecomputeApi`):
  - DPD history rows and the loan's current DPD (instalment demand minus value-dated receipts, reversals net out as if the
    receipt never happened); interest accrual rows (opening principal as-of each date, cumulative accrued-not-due);
  - late-payment (penal) charges that would not have been levied because the instalment was already paid on the levy date:
    an unpaid one is cancelled (ledger + GL reversed, dedup key released so the nightly job levies it again if the
    instalment turns overdue after a reversal), a part-paid one is only reported (`penalNeedsReview`);
  - the borrower's current asset classification is re-run. Past classification rows, provisions and frozen report
    snapshots are not rewritten (they are what was reported then).
  - A backdated receipt no longer pays charges levied after its value date. Loans with a restructure / reschedule / ROI reset /
    due-date change on or after the date, non-serviced loans, and dates beyond `secureedge.lms.recompute.max-backdate-days`
    (180) are recorded as UNSUPPORTED in `lms_recompute_run` instead of being recomputed. If month-end accrual GL was already
    posted for the period, the run reports `accrualGlTrueUpRequired` (no automatic GL true-up).
  - `POST/GET /api/v1/lms/loan-accounts/{id}/recompute` (`LMS_RECOMPUTE:RUN` / `VIEW`); switch off the automatic trigger with
    `secureedge.lms.recompute.auto=false`.
- Task 33 - month-end jobs (Blueprint 10.3, 13.1b):
  - `MonthEndAccrualGlJob` (EOD #80, the blueprint's InterestGlCapitalisationJob): interest accrued since the last due date
    but not yet due is booked at month-end (Dr `INTEREST_ACCRUED` / Cr `INTEREST_INCOME`, value date = month-end) and
    `AccrualReversalJob` (#85) reverses it on the first EOD of the next month, because the EMI-due posting then books the
    whole instalment interest. GL only; the loan ledger is not touched; NPA loans are skipped. Holiday days between business
    days are accrued. `lms_accrual_gl` (one row per loan and month-end) makes it idempotent. New GL account
    `INTEREST_ACCRUED` (dev GL code, replace with the bank's). `GET /lms/month-end/accrual-gl?asOf=` (`REPORT:MIS`).
  - `RegulatoryReturnsJob` (#118): generates every active return of `cfg_regulatory_return` (CRILC_SMA, PROVISIONING,
    NPA_MOVEMENT, PORTFOLIO) as at the month-end and keeps the run history (`rpt_regulatory_return_run`).
    `GET /lms/regulatory-returns`, `GET .../{code}/runs`, `POST .../{code}/generate?asOf=&force=` (`REPORT:REGULATORY`);
    files download with `/reports/requests/{id}/download`. Output is CSV until the bank's XBRL / CIMS formats are known.
    A failed report is recorded on its run and does not stop EOD.
  - `MonthEndApi` (platform.batch): one month-end rule for month-end jobs: the last calendar day, or a catch-up on the first
    EOD after a month-end that had no EOD (holiday, upgrade).
- Task 32 - charge master and levy points (bank schedule of charges):
  - Charge master `cfg_charge_type` (name, levy point, GST default, free document copies per financial year, manual
    allowed): `GET /admin/charge-types[/{code}]`, `PUT|DELETE /admin/charge-types/{code}` through the configuration
    maker-checker (`/admin/config-changes`). `cfg_product_charge.charge_code` now references it (PCH-107 for unknown codes).
  - `GET /products/{code}/schedule-of-charges`.
  - Manual charges with maker-checker: `GET .../charge-requests/available`, `POST|GET .../charge-requests`,
    `POST .../charge-requests/{rid}/decision` (`lms_charge_request`; permissions `LMS_CHARGE:REQUEST|APPROVE`).
  - Document copies issued to the customer: `POST|GET .../document-issues` (NOC, SOA, interest certificate, schedule);
    free within the yearly quota, then the product's document charge (`lms_document_issue`; `LMS_DOCUMENT:ISSUE`).
  - Automatic levy points: charges configured at DISBURSAL (stamp duty, CERSAI) on full disbursal; DUE_DATE_CHANGE fee on
    approval of a due-date change. Demo values for the new charges in the dev seed.
- Task 30 (Blueprint 5.1.6, 8.3, 9.3) - charge waiver, EMI due-date change and floating-rate ROI reset:
  - Charge waiver with maker-checker: `GET /lms/loan-accounts/{id}/charges`, `POST|GET .../waivers`,
    `POST .../waivers/{wid}/decision`. `lms_waiver`, `lms_charge.waived`; ledger WAIVER CHARGE CR; GL reverses the levy
    (Dr charge income, Dr GST payable / Cr charge receivable). Permissions `LMS_WAIVER:REQUEST|APPROVE`.
  - EMI due-date change with maker-checker: `POST|GET .../due-date-change-requests`, `POST .../{rid}/decision`.
    New schedule version from the next unraised instalment; EMI and count unchanged; interest for the days moved added
    to (or taken off) that instalment. `lms_due_date_change`; permissions `LMS_DUE_DATE:REQUEST|APPROVE`.
  - Benchmark rates with maker-checker: `GET|POST /admin/benchmark-rates`, `POST /admin/benchmark-rates/{id}/decision`
    (`cfg_benchmark_rate`, permissions `ADMIN_BENCHMARK:VIEW|CREATE|APPROVE`).
  - ROI reset for floating-rate loans: `GET .../roi-reset/preview`, `POST .../roi-reset`, `POST /lms/roi-resets/run`
    (bulk, one loan per transaction). New ROI = approved benchmark rate in force + loan spread (fixed on the first
    reset from the rate at disbursal); CHANGE_EMI or CHANGE_TENURE. Loans now carry `interest_type`, `benchmark`,
    `spread`, `roi_reset_on` (copied from the product version at handoff); `lms_modification.old_roi|new_roi`.
    Permission `LMS_ROI_RESET:APPLY`.

## Unreleased
### Added
- Task 31, admin APIs with maker-checker and audit: `/api/v1/admin/products/{id}/charges`, `/products/{id}/checklist`,
  `/scorecards` (immutable versions) and `/delegation-matrix`. Writes return 202 with a PENDING request; another admin
  approves or rejects under `/api/v1/admin/config-changes` (new `cfg_change_request`, permissions `ADMIN_CONFIG:VIEW` /
  `ADMIN_CONFIG:APPROVE`). The requester cannot approve their own change (CFG-103).

## 0.19.0 — 2026-12-02
### Added
- Communication layer `platform.communication` (Blueprint 16.4 – 16.7): journeys / steps (`com_journey`,
  `com_journey_step`) with triggers DISBURSAL, DUE_MINUS_N, BOUNCE, DPD, PTP_BROKEN, CLOSURE and conditions
  (auto-debit, high bounce-risk); messages (`com_message`) with dedupe key, window, expiry and outcome; calls
  (`com_call`, bot and human, recording / transcript keys, retention, PTP, sentiment, conduct flags); conversations;
  preferences / consents; pauses; payment links; frequency caps; approved templates and versioned scripts.
- Seeded STANDARD journey implementing the whole 16.4 table; EOD #11 `ReminderJourneyJob` (replaces NotificationJob);
  disbursal, NACH bounce, broken promise and closure trigger their steps (welcome e-mail with the KFS copy, NOC e-mail).
- Guardrails (16.5): 08:00–19:00 hard window, per-customer caps, WhatsApp opt-in + Meta templates + 24 h session, DLT-only
  SMS, signed e-mail unsubscribe, grievance officer on recovery messages, voice disclosure / opt-out / conduct-checked
  maker-checker scripts, transcript conduct flags with ops alert, recording deletion after retention, no bot calls beyond
  90 DPD, pause on dispute / complaint / "talk to a human", "stop calls", AI consent, PII-masked content, fallback channels.
- Ports + mocks: `WhatsAppPort`, `VoicePort`, `PushPort`, `PaymentLinkPort`, e-mail attachments; `none` adapters for
  production until providers are chosen; HMAC webhooks for WhatsApp, voice and payment links (receipt mode UPI).
- AI (16.3) rule baselines: NACH_BOUNCE_PREDICTION, EMI_REMINDER_ORCHESTRATION, WHATSAPP_BOT, CALL_MONITORING; VOICE_AGENT
  switch / consent / ASSIST hand-off.
- Collections: bot promises recorded on the case (case opened if needed), call-back and dispute-review tasks, human calls
  logged to `com_call`; reminders now come from the journey (collection reminder SMS retired).
- UI: loan **Communication** tab (timeline, calls, conversations, payment links, preferences, pauses) and
  **Administration → Communication** (journey steps, caps, scripts with maker-checker). `docs/COMMUNICATION.md`.
### Changed
- DPD 31–60 bucket is tele-calling + bot (Blueprint 16.4); field visits from DPD 61.
- Recovery SMS templates (NACH_BOUNCED, EMI_MISSED, COLLECTION_REMINDER) carry the grievance officer (new DLT ids).
- CORS allows PATCH (journey step edits).


## 0.18.0 — 2026-12-02
### Added
- AI layer foundation (`platform.ai`, Blueprint 16 Phase A): `AiGateway`, all 35 `AiFeature`s (default OFF), modes
  OFF / SHADOW / ASSIST / AUTO, scope resolution channel > branch / region > product > global, thresholds, allowed
  hours, cost limit, DPDP consent for customer-facing features, prompt-injection check, PII masking for external
  providers (Aadhaar always removed), inference log with model / prompt version, model registry, maker-checker switch
  changes, kill switch, automatic OFF on error rate / cost with ops alert, human feedback, monitoring. `docs/AI.md`.
- Blueprint 16.2 #15 sanction consistency check before eSign (built-in on-premise RULES provider): 26 checks across
  the sanction, KFS record and the numbers printed in the sanction letter, KFS and agreement; AUTO blocks with
  readable reasons (`DOCN-113`, durably audited).
- UI: Administration → AI settings (switches, approvals, kill switch, monitoring); AI checks panel on applications
  with correct / partly right / wrong feedback.

## 0.17.0 — 2026-12-02
### Added
- SpotBugs + FindSecBugs gate in `mvn verify` (0 findings). 200 initial findings triaged: framework categories excluded
  with reasons, 30 reviewed false positives excluded by class + method, real issues fixed. Gate proven to fail on a
  planted `Math.abs(hashCode())`.
- Focused Checkstyle gate (`config/checkstyle.xml`, validate phase): defects and coding rules rather than formatting.
- `PiiLogMaskingTest.adversarialInputIsLinear` (ReDoS review of the log masker).
### Fixed
- KFS OTP hash comparison used the platform default charset; now UTF-8.
- Mock CBS account number from `Math.abs(hashCode())` could be negative; `floorMod`.
- 19 unused imports, 13 over-long lines; perf report printed with System.out (bypassed masking) - now logged.

## 0.16.0 — 2026-12-02
### Added
- EOD performance harness `EodPerformanceTest` (tag `perf`, excluded from normal builds): one loan through the real
  LOS flow, cloned N times with its own borrowers, 50 extra collection agents; times an ordinary day, a due day and
  a month-end with every loan overdue. Results in `docs/PERFORMANCE.md`.
- `LookupIndexIntegrationTest`: the build fails if a lookup column (`*_id`) has no index (exemptions need a reason).
### Fixed
- **Missing index on `lms_loan_account.customer_id`**: borrower-level IRACP classification scanned every loan per
  borrower - quadratic (~10^10 row reads at 1 lakh loans; >10 min and still running, now 74 s). 21 other lookup
  columns indexed (receipts by loan, allocations by receipt, LOS mandate / e-sign by application, ...).
- Collection allocation queried every agent's coverage and load per case and counted all open cases each time
  (quadratic): agent pool cached per minute, loads kept in memory during the run (841 s → 97 s for 1 lakh cases, 52 agents).
- Result: EOD at 1 lakh loans - ordinary day 7.0 min, due day 14.1 min, worst-case month-end 15.7 min (target 2 h).

## 0.15.0 — 2026-12-02
### Added
- JaCoCo coverage gate in `mvn verify` (Blueprint 14): ≥ 75% lines overall, ≥ 90% per financial-core package.
- Tests: receipt guards and reversal edge cases (charge re-opened, NPA interest back to suspense), admin configuration
  (products, branch hierarchy, masters, policy rules incl. unsafe / unknown expressions, users and password policy).
  Coverage 86.9% → 90.7%.
- Mandatory PII masking in logs (`logback-spring.xml`): masking converters replace %m / %msg / %message / %wEx, so every
  line - including library messages and stack traces - masks PAN, Aadhaar, mobile, account numbers, e-mail and secrets.
- JSON logs in UAT / prod (`MaskingJsonLayout`: @timestamp, level, logger, thread, traceId, message, stack); banner off.
### Fixed
- The business-date roll closed the old day and opened the next in two transactions; a request in between found no
  current business date (seen as an outbox poller crash). Now one transaction.
### Removed
- `ReceiptService.systemReverse` - never called (late NACH returns after a success are not handled yet; listed as a gap).

## 0.14.0 — 2026-12-02
### Added
- EOD #1 `EodPreCheckJob`: stops EOD while a CBS payout is pending; then locks the day - money postings refused
  (`BAT-102`), outbox paused - until the date rolls; audited `POST /admin/eod/reopen`.
- EOD failure alerts (`EodFailedEvent` → SMS to `OPS_ALERT_MOBILES`, e-mail to `OPS_ALERT_EMAILS`); `EmailPort` + mock.
- EOD #11 `NotificationJob`: EMI reminder 3 days before due, missed-EMI SMS on DPD 1; window-bound SMS queue
  (08:00-19:00 IST, mobile encrypted, idempotent).
- EOD #9 companion `StaleDraftJob`: drafts untouched for 30 days cancelled (system reason STALE_DRAFT).
- Runbook `docs/runbooks/eod-failure.md`; EOD page shows the lock and offers reopen with a reason.
### Fixed
- Sanction / rejection register and deviation report filtered real timestamps with business dates, dropping rows
  whenever the business date and calendar differ (midnight EOD, holidays); they now filter by IST calendar date.

## 0.13.0 — 2026-12-02
### Added
- `lms.reporting`: all Blueprint 13.2 reports as `ReportDefinition`s, preview + async CSV + audited download,
  EOD #12 ReportSnapshotJob (rpt_loan_snapshot), month-end BureauReportingFileJob (CIC file), CRILC data.
- Statement of account and interest certificate PDFs (`/loan-accounts/{id}/documents/{type}`); shared
  `IndianFormat` for documents (KFS formatter delegates to it).
- Architecture rule: read-only transactions must not write audit records.
- UI: Reports page, SOA / interest certificate buttons on Loan 360; e2e `e2e-reports.mjs`.
### Fixed
- Report preview wrote audit inside a read-only transaction (PostgreSQL refuses nextval()).
- Audit and agent-activity reports default to wall-clock IST dates, not the business date.
- Loan numbers wrapped at "/" in PDFs; amounts in customer documents use Indian grouping.
- Collection activities were time-stamped by the database clock while the recovery window and daily contact cap use
  the application clock; they now share one clock (surfaced when the test clock and real date diverged).
- Lifecycle test counted CBS calls of other tests' loans; now scoped to its own disbursal.

## 0.12.0 — 2026-12-01
### Added
- Restructuring (maker-checker): capitalised overdue interest, interest-only months, new ROI / tenure, new schedule
  version, RBI downgrade to sub-standard and monitoring-period upgrade block (`AssetClassifier`).
- LOSS marking and technical write-off (maker-checker) with provision utilisation, interest-suspense reversal,
  charge waiver, continued recovery (bad debts recovered).
- Excess refund payout via the CBS outbox (idempotent handler).
- UI: Restructure & NPA actions card, Refund button, status badges; e2e `e2e-restructure.mjs`.
### Changed
- Moratorium in restructuring is interest-only instalments (capitalising future interest would recognise unearned income).

## 0.11.0 — 2026-12-01
### Added
- `lms.collection`: EOD #8 case allocation (least loaded, branch coverage), strategy by bucket with escalation and
  legal-review task, activities and promise-to-pay (KEPT / BROKEN at EOD), field receipts, reassignment, reminder SMS.
- RBI recovery-conduct guardrails: calls / visits / PTP / reminders only 08:00-19:00 IST (injectable `Clock`), daily
  contact cap; agents see allocated cases only (LMS_LOAN:VIEW removed from COLLECTION_AGENT).
- `UserApi.activeUsersWithRole`; dev users agent1, agent2, cmgr.
- UI: My collection cases, Collections (manager), case screen; e2e `e2e-collection-cases.mjs`.
### Fixed
- Collection job failed for every 90+ DPD loan (untyped NULL parameter in SQL) - found by the full suite.
- PTP query referenced a non-existent column; tests now assert every EOD completes so a failing job cannot hide.
- A promise due today is settled at today's EOD, not a day late.

## 0.10.0 — 2026-12-01
### Added
- `lms.servicing`: foreclosure quote (stored, valid on its date; RBI no-charge rule for floating-rate loans to
  individuals), foreclosure, part-prepayment with reduce-EMI / reduce-tenure and new schedule version, `lms_modification`.
- `lms.closure`: EOD LoanClosureJob and foreclosure closure, NOC PDF, mandate cancellation, 30-day document-release
  tracking with delay compensation, excess-refund task, closure SMS.
- `ForeclosureCalculator`, `EmiCalculator.tenureFor`, `DatedScheduleCalculator.continuing` with golden tests;
  servicing integration test; UI prepay / foreclose card, closure panel, modifications tab.
### Fixed
- Prepayment charge was shown on the amount tendered but levied on the principal part; both now use the amount prepaid.
- Closed loans showed future instalments as "Scheduled"; they now read "Closed".

## 0.9.0 — 2026-12-01
### Added
- `lms.assetclassification`: IRACP borrower-level classification (EOD #7) from `cfg_asset_class_rule`, NPA ageing,
  upgrade only on full clearance; NPA income reversal + interest suspense + cash-basis recognition; month-end
  provisioning from `cfg_provision_rate` with GL; portfolio asset-quality API.
- `AssetClassifier`, `ProvisionCalculator` with boundary / hand-computed tests; two-loan IRACP integration test.
- UI: asset-class badge on Loan 360, Asset quality page.
### Fixed
- Provisioning catch-up decision changed during a run (it looked at rows the job itself writes), leaving later
  loans without an as-of date. Now derived from EOD history only - stable and restart-safe (found on the dev
  database upgrade, fixed by re-running the failed EOD).

## 0.8.0 — 2026-12-01
### Added
- `lms.charges`: penal (late-payment, once per overdue instalment, EOD #5) and bounce charges from
  `cfg_product_charge`, not capitalised, appropriated first.
- NACH / AutoPay: EOD #3 presentation on the due date, re-presentation after N days, response ingestion
  (SUCCESS → NACH receipt, BOUNCED → bounce charge + SMS), `NachPort` + mock; ops "NACH responses" screen.
- Receipt reversal with maker-checker (ledger REVERSAL entries, GL reversed); system reversal hook.
- EOD #10 GlPostingJob → `CbsPort.postJournal` (aggregated, balanced, idempotent per batch); column-level
  grant so only the posted flag can change on the append-only GL.
- UI: charges tile, Receipts tab (request / approve reversal), NACH tab; e2e `e2e-collections.mjs`; dev user `accounts`.
### Changed
- Receipts appropriate open charges first (Blueprint 5.3); tests updated accordingly.

## 0.7.0 — 2026-12-01
### Added
- LMS Phase 4 core: `lms.loanaccount` (account from LOS handoff, immutable ledger, derived balances, dated
  schedule with broken-period interest, EMI demand, daily accrual, DPD), `lms.disbursal` (beneficiary
  re-verification, Idempotency-Key, CBS payout via outbox, LOS → DISBURSED), `lms.repayment` (receipts with
  Blueprint 5.3 appropriation).
- Platform: transactional outbox (`int_outbox`, SKIP LOCKED dispatcher, backoff), `CbsPort` + mock,
  `platform.accounting` (balanced journals, GL code mapping), EOD runner (`bat_job_run`, `bat_job_error`,
  advisory lock, holidays), SanctionExpiryJob.
- `DatedScheduleCalculator`, `Appropriation` with golden tests; full loan-lifecycle integration test.
- UI: Loan accounts list, Loan 360 (disburse, receipt, schedule, statement, DPD), End-of-day page.
### Fixed
- Outbox / EOD per-item work joined the outer transaction (one failure would roll back all) - now REQUIRES_NEW.
- Beneficiary re-verification compared an enum with a String (always false) - caught by the lifecycle test.

## 0.6.0 — 2026-12-01
### Added
- LOS stage 7 — `los.documentation`: sanction letter, KFS and loan agreement PDFs (Thymeleaf → OpenHTMLtoPDF,
  bundled Noto Sans for ₹), KFS shown → OTP acceptance (time / IP / device), eSign with HMAC-verified
  idempotent callback, e-NACH / UPI AutoPay mandate.
- LOS stage 8 — `los.predisbursal`: checklist, condition clearing, READY_FOR_DISBURSAL + `ApplicationReadyForDisbursalEvent`.
- `ScheduleCalculator` (last-instalment rounding) and `AprCalculator` with golden tests.
- `platform.notification` (ntf_notification, DLT SMS templates); `SmsPort`, `EsignPort`, `MandatePort` + mocks;
  dev-only endpoints for SMS and eSign simulation.
- UI: documentation & KFS panel, pre-disbursal panel; e2e `e2e-closing.mjs`; dev user `ops` (operations).
### Fixed
- Integration-test support chose the antivirus adapter lazily; while clamd was starting this could leave no
  scanner bean. Decided once now.

## 0.5.0 — 2026-12-01
### Added
- LOS stage 5 — underwriting: `platform.rules` (versioned policy rules, safe expression engine, admin API),
  `los.underwriting` (policy check, deviations L1–L3 with justification, appraisal note, submit, deviation decisions).
- LOS stage 6 — sanction: `platform.workflow` (delegation matrix, wf_task inbox `/tasks/my`), `los.sanction`
  (APPROVE / REJECT / SEND_BACK / RECOMMEND, terms lock, EMI + processing fee + GST, conditions, query
  resolution, re-sanction, expiry).
- Hard-reject policy rules evaluated at credit completion (reason code per rule).
- `FeeCalculator` with golden tests; `cfg_product_charge` (processing fee).
- UI: underwriting and sanction panels, "My tasks" inbox; dev users bm / rm / hocc (sanctioning authority).
### Fixed
- `UserApi.displayNames` returned an immutable map whose `get(null)` throws: any view with an undecided item
  (e.g. a pending deviation) failed. Now always a HashMap; regression covered by the deviation tests.

## 0.4.0 — 2026-11-30
### Added
- LOS stage 4 — credit assessment: `los.credit` module; consent, bureau pull with reuse, obligations,
  collateral, eligibility + scorecard, hand-off to UNDERWRITING or auto-reject (`SCORECARD_REJECT`).
- `CreditBureauPort` with mock and "none" adapters; `EligibilityCalculator`, reverse EMI; `ScorecardEngine`.
- Config: `cfg_scorecard*` (STD_RETAIL v1), product `max_foir` / `max_ltv`; permissions `LOS_CREDIT:*`.
- docs/REQUIREMENTS_TRACEABILITY.md: every blueprint requirement with status and evidence.
- Test helper `LosJourney` drives an application through all built stages.
- UI: credit assessment panel; web e2e `e2e-credit.mjs`.
### Fixed
- Dev seed now sets product FOIR/LTV itself (repeatable seed runs after versioned migrations on a fresh DB).

## 0.3.0 — 2026-11-30
### Added
- LOS stage 3 — documents: `platform.document` + `los.documents` modules, `doc_document`, `cfg_document_checklist`.
- ClamAV adapter (clamd INSTREAM, fail closed) and encrypted filesystem storage behind integration ports.
- Upload / verify / reject / download / complete APIs; permissions `LOS_DOC:UPLOAD|VERIFY|COMPLETE`.
- `AuditApi.recordSecurityEvent` for events that must survive a rolled-back action.
- Deployment: `clamav` service, `documents` volume, nginx 12m body + JSON 413, backups include documents.
- UI: documents panel; accessible user-menu label; `api.upload` / `api.download` helpers.

## 0.2.0 — 2026-11-30
### Added
- LOS stage 2 — KYC: `los.kyc` module, `platform.integration` module (Verify Edge port, HTTP + mock adapters, `int_api_log`).
- Automatic PAN checks after submit; officer review with maker-checker; complete KYC; reject with reason.
- Name matching (Jaro-Winkler, initials, honorifics, word order) with golden tests.
- Permissions `LOS_KYC:RUN`, `LOS_KYC:DECIDE`, `LOS_KYC:COMPLETE`, `LOS_APPLICATION:REJECT`.
- UI: KYC & verification panel, bank-details and review dialogs; rejection reason in summary.
### Changed
- Production profile defaults Verify Edge to `http` and fails fast without a base URL.
- UI logout clears the local session before calling the server (logout can no longer be lost).
- UI shows stage-change messages only together with the refreshed application.

## 0.1.0 — 2026-11-30
### Added
- Platform foundation: common, audit, batch (business date), masters, product, customer, user, security modules.
- LOS application capture: draft, auto-save, co-applicant/guarantor, duplicate check, submit, cancel, search, 360 view.
- Branch administration API (`ADMIN_MASTERS:MANAGE`).
- Production deployment kit: Docker images, compose stack with TLS proxy and certbot, operational scripts.
- DB hardening: schema owner vs DML-only app user; append-only audit tables.
- CI workflow (tests, architecture gate, shellcheck, Docker build, OWASP report).
