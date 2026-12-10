# Blueprint coverage

What exists today versus the 7 phases in Blueprint §15.1. Update this file in every release.

## Done

**Phase 0 — Foundation:** Spring Boot + Modulith skeleton with enforced boundaries; Flyway per module;
`platform.common` (Money, Rate, errors, ApiResponse envelope, traceId, AuditableEntity, PII crypto,
EMI calculator with golden tests); security (JWT + refresh rotation, RBAC from DB, data scope,
lockout, password policy, forced change); audit trail + login audit (append-only at DB level);
masters (branch hierarchy with admin API, reason codes, lookups); business date; docker-compose;
ModularityTest + ArchUnit rules; CI pipeline; production deployment kit.

**Phase 1 (partial):** loan product master (versioned by effective date) with admin API; customer
master with PAN dedupe; user/role admin API.

**Phase 2 (partial) — LOS stage 1, application capture:** draft create/auto-save, co-applicant and
guarantor, duplicate check, product limits, purpose, age, submit → KYC_PENDING, cancel with reason,
full state machine (all Blueprint 4.3 transitions defined), stage TAT, work-queue search, 360 view,
public EMI calculator; React UI for all of it.

**Phase 2 (partial) — LOS stage 2, KYC:** PAN, mobile→UPI name, bank-account penny drop and IFSC
checks through a Verify Edge port (HTTP adapter with retry/timeout/masked logging + deterministic mock),
`int_api_log`, configurable required checks per role/product, name matching with golden tests, automatic
PAN checks on submit (async event listener), officer review with maker-checker, provider-outage →
manual review, complete KYC (→ DOCS_PENDING), reject with reason + `ApplicationRejectedEvent`; UI panel.

**Phase 2 (partial) — LOS stage 3, documents:** product/role checklist (`cfg_document_checklist`),
upload with ClamAV scan (fail closed, tested against the real engine with EICAR), file type by magic
bytes, AES-256-GCM encrypted storage with SHA-256 integrity, verify/reject with uploader ≠ reviewer,
audited downloads, hand-off DOCS_PENDING → CREDIT_ASSESSMENT; UI documents panel.

**Phase 2 (partial) — LOS stage 4, credit assessment:** DPDP consent before bureau pull, bureau port
+ deterministic mock, report reuse inside validity (no second paid call), encrypted raw report,
obligations from bureau with audited exclusions, collateral, eligibility (FOIR / reverse EMI / LTV,
golden-tested), versioned configurable scorecard with explainable breakdown, stale-assessment guard,
hand-off to underwriting or auto-reject on grade; UI credit panel.

**Phase 2 complete — LOS stages 5–6, underwriting and sanction:** versioned policy rules with a safe
expression engine (hard rejects at credit completion, deviations L1–L3), appraisal note, delegation of
powers with task routing (`/tasks/my`), deviation approval and sanction with maker-checker, APPROVE /
REJECT / SEND_BACK / RECOMMEND, locked terms with EMI and processing fee + GST, conditions, re-sanction,
expiry logic; UI underwriting + sanction panels and inbox.

**Phase 3 complete — LOS stages 7–8:** sanction letter, KFS (APR, all-in cost, illustrative schedule) and
loan agreement generated as PDFs; KFS shown → OTP acceptance with time/IP/device; eSign only after KFS
acceptance (HMAC-verified idempotent callback); e-NACH / UPI AutoPay mandate on the verified account;
pre-disbursal checklist with condition clearing; READY_FOR_DISBURSAL with the LMS handoff event.
Providers (SMS, eSign ASP, NACH sponsor bank) are mocks until the bank's contracts are available.

**LOS is functionally complete: capture → ready for disbursal → DISBURSED.** Since 0.19: Aadhaar OTP, CKYC, cheque OCR
and FRMS checks; DP note, schedule of charges, Hindi KFS, legal clauses by admin API; customer told of every credit
decision (rejection letter with the main reason + SMS + e-mail; sanction SMS + e-mail with sanction letter and KFS);
customer-declared obligations in FOIR; document checklist by employment type; documents on S3 or the filesystem.
What is left for LOS is the bank's inputs and vendor contracts (Verify Edge IP whitelist, DLT template ids, KUA/ASA,
CERSAI, eSign ASP, NACH sponsor bank, FRMS, bureau, legal text) and the optional items listed under Known gaps.

**§16.4 – 16.7 communication layer (0.19):** reminder and collection journey (disbursal, due − 7 / − 3 / − 1, bounce,
DPD buckets, broken promise, closure) across SMS, WhatsApp, e-mail, push, voice bot and tele-caller hand-off, with every
16.5 guardrail (08:00–19:00, caps, opt-in, DLT / Meta templates, unsubscribe, grievance officer, disclosure, approved
scripts, conduct monitoring, recording retention, pause on dispute, stop calls, talk to a human, AI consent); WhatsApp
bot and voice-bot PTP capture into collections; UPI payment links posting receipts; admin and loan screens.

**Phase 4 (core) — LMS:** loan account from the handoff, immutable ledger with derived balances, disbursal
with beneficiary re-verification and CBS payout through the transactional outbox (retry, idempotency),
dated schedule with broken-period interest, EOD framework (due, accrual, DPD, sanction expiry,
business-date roll with holidays), receipts with the Blueprint 5.3 appropriation, balanced GL journals.
Phase 4 completion (0.8): NACH / AutoPay presentation, response ingestion, bounce charge + re-presentation,
late-payment charges (not capitalised, appropriated first), receipt reversal with maker-checker, EOD GL
posting to CBS.

**Phase 5a — IRACP (0.9):** borrower-level SMA / NPA classification with NPA ageing, upgrade only on full
clearance, NPA income reversal and suspense accounting, month-end provisioning (secured / unsecured
rates, GL), portfolio asset-quality view.

**Phase 5b — servicing and closure (0.10):** foreclosure quote (RBI floating-rate waiver), foreclosure,
part-prepayment with reduce-EMI / reduce-tenure rescheduling, closure (EOD or foreclosure) with NOC,
mandate cancellation, 30-day document-release tracking and refund task.

**Phase 5c — collections (0.11):** case per overdue loan, strategy by bucket, least-loaded allocation, escalation
tele → field → legal, PTP tracking, field receipts, agents limited to allocated cases, RBI 08:00–19:00 window
and daily contact cap enforced server-side, reminders only in the window.

**Phase 5 complete (0.12):** restructuring with maker-checker (capitalised overdue interest, interest-only
months, RBI downgrade and monitoring period), LOSS marking and technical write-off with recovery tracking,
excess refund payout through the CBS outbox.

**Phase 6a — reports (0.13):** every Blueprint 13.2 report (pipeline, sanction / rejection register, deviations,
disbursal register, DCB, DPD-SMA, NPA movement, provisioning, portfolio, NACH, collection agents, CIC file,
CRILC data, audit activity), daily MIS snapshot, async CSV with audited download, month-end CIC file,
statement of account and interest certificate PDFs.

For the full requirement-by-requirement picture see **docs/REQUIREMENTS_TRACEABILITY.md**.

## Next (in Blueprint order)

| Item | Blueprint |
|---|---|
| Document checklist, policy rule engine, scorecards, delegation matrix + admin APIs | Phase 1, §10.7–10.9 |
| Aadhaar OTP eKYC, CKYC search/download, cheque OCR (new check types + adapters) | Phase 2, §11 |
| Confirm Verify Edge API contract and switch UAT to `http` | §11 |
| Integration outbox (needed for side-effect calls: CBS, SMS) | §11.1 |
| Customer rejection communication (listen to `ApplicationRejectedEvent`) | §4.4, notification module |
| Sponsor-bank NACH file formats, real CBS adapter, CBS ↔ LMS reconciliation report | Phase 4 follow-up |
| Manual LOSS marking (maker-checker) | Phase 5 |
| ROI reset on benchmark change, due-date change | Phase 5 follow-up |
| Hardening: NotificationJob, EOD alerts + runbook, JSON logs with masking, quality gates, EOD performance test | Phase 6 |
| AI layer (§16): vendor models for the remaining 2 LOS / 12 LMS features; real WhatsApp BSP, voice and payment-aggregator adapters | §16, §11 |
| Bank's legal agreement text, DP note and schedule-of-charges templates; Hindi KFS | Phase 3 follow-up |
| Schedule SanctionExpiryJob in the EOD framework | Phase 4 |
| Real bureau adapter + monthly CIC submission file (after the bank's choice) | §11 |
| S3/MinIO or bank DMS adapter behind `DocumentStoragePort` | §6.2 |
| Bureau pull, eligibility/FOIR, underwriting, deviations, sanction with maker-checker | Phase 2, §10.6 |
| KFS/sanction letter templates, eSign, mandate, pre-disbursal, LMS handoff | Phase 3 |
| LMS core, EOD, IRACP, servicing, closure, reports | Phases 4–6 |
| AI layer (`platform/ai`, switches default OFF) | §16 |

## Known gaps / follow-ups in what is built

* Credit: DSCR for business (MSME) loans is not built - needed only when an MSME product is launched.
* Online channel (customer self-service, `CUSTOMER` role) - not built; needs the bank's decision and the web app.
* Aadhaar offline XML eKYC - not built (OTP eKYC is).
* Large files are held in memory during upload (10 MB cap keeps this safe); streaming can come with S3.
* KYC "manual verification task" is represented by the REVIEW state in the KYC panel; a generic
  work queue (`wf_task`) arrives with the workflow module.
* Name matching does not handle Hindi/regional-script transliteration (planned with AI feature §16.2 #5).

* Admin screens in the UI (users, branches, products) — APIs exist, use Swagger meanwhile.
* Customer self-service (`CUSTOMER` role) has no permissions yet — online channel comes with KYC/eSign.
* 2FA for staff (Blueprint 12.1) — planned with the IdP decision (Keycloak / bank IdP).
* PII key rotation job (re-encrypt `cus_customer`) — not built; keys are permanent until then.
* JSON log format with PII-masking filter (Blueprint 7.4 rule 12) — logs are plain text with traceId.
* Checkstyle / SpotBugs / Sonar gates — CI runs tests, ArchUnit, shellcheck, OWASP (report-only).
* Coverage gate (JaCoCo report is generated; thresholds to be enforced once LMS financial core lands).
* `react-router-dom` 6.30.6 has a *moderate* advisory fixed only in v7 — plan the v7 migration.
* View mapping is hand-written instead of MapStruct (combines two modules' data); revisit later.
* Blueprint open decisions §15.3 (Oracle vs PostgreSQL, CBS, bureau, BPMN, first products) are still open.
