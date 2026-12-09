# Architecture

Follows Blueprint §6–8. This page describes what is **built**; the blueprint remains the source of
truth for what is planned.

## 1. One deployable, strict modules

One Spring Boot JAR and one PostgreSQL schema. Inside, each module is a package annotated with
`@ApplicationModule`. Modules talk to each other **only** through their `api` package (Java interfaces
+ DTO records) or domain events. `ModularityTest` (Spring Modulith `verify()` + ArchUnit) fails the
build on any violation — e.g. LOS touching `platform.customer.domain.CustomerRepository`.

Module detection is `explicitly-annotated` (set in `application.yml`), which lets modules nest under
`platform/`, `los/` and `lms/`. Without that setting Modulith creates parent modules and the
boundaries break — do not remove it.

```
                        ┌───────────────────────── los.application ─────────────────────────┐
                        │ create draft · auto-save · co-applicants · submit · cancel · 360   │
                        └──┬──────────┬──────────┬──────────┬──────────┬──────────┬─────────┘
                           │ api      │ api      │ api      │ api      │ api      │ api
  platform.  product   masters   customer   security   batch     audit     user
                          │           │                    (business date)
                     platform.common  (OPEN module: Money, errors, envelope, crypto, UserContext)
```

| Module | Owns (tables) | Public API |
|---|---|---|
| platform.common | — | `Money`, `Rate`, `BusinessException`, `ApiResponse`, `PiiCrypto`, `CurrentUser`, `EmiCalculator` |
| platform.audit | `aud_audit_log`, `aud_login_log` | `AuditApi.record(...)`, `recordLogin(...)` |
| platform.batch | `bat_business_date` | `BusinessDateService.today()` |
| platform.masters | `mst_branch`, `mst_reason_code`, `mst_lookup` | `MastersApi` (branch subtree, reason/lookup validation) |
| platform.product | `cfg_loan_product` | `ProductApi.findEffective(code, date)` |
| platform.customer | `cus_customer` | `CustomerApi.findOrCreateIndividual(...)` (masked DTOs only) |
| platform.user | `sec_user`, `sec_role`, `sec_permission`, mappings, `sec_password_history` | `UserApi.authenticate`, `displayNames` |
| platform.security | `sec_refresh_token` | `DataScopeService` |
| platform.integration | `int_api_log` | `IdentityVerificationPort` (PAN, mobile→UPI, penny drop, IFSC), `VirusScanPort` (ClamAV), `DocumentStoragePort` (encrypted files), `CreditBureauPort`, `SmsPort`, `EmailPort`, `EsignPort`, `MandatePort`, `WhatsAppPort`, `VoicePort`, `PushPort`, `PaymentLinkPort` |
| los.application | `los_application`, `los_applicant`, `los_employment_income`, `los_status_history`, `los_application_counter` | `ApplicationApi` (incl. `completeKyc`, `reject`), events `ApplicationSubmittedEvent`, `ApplicationStatusChangedEvent`, `ApplicationRejectedEvent` |
| los.kyc | `los_kyc_verification`, `cfg_kyc_requirement` | `KycApi.verifiedBankAccount` |
| platform.document | `doc_document` (+ encrypted files) | `DocumentApi` (store, list, open, review) |
| los.documents | `cfg_document_checklist` | — (REST only) |
| platform.rules | `cfg_policy_rule` | `RulesApi.evaluate` |
| platform.workflow | `cfg_delegation_matrix`, `wf_task` | `DelegationApi`, `TaskApi` |
| los.underwriting | `los_policy_result`, `los_deviation`, `los_appraisal_note` | `UnderwritingApi` |
| los.sanction | `los_sanction`, `los_sanction_condition`, `los_query` | `SanctionApi`, `ApplicationSanctionedEvent` |
| platform.accounting | `acc_gl_code`, `acc_gl_entry` | `AccountingApi.post` (balanced journals) |
| lms.loanaccount | `lms_loan_account`, `lms_ledger_entry`, `lms_repayment_schedule`, `lms_installment_due`, `lms_interest_accrual`, `lms_dpd_history` | `LoanAccountApi` |
| lms.disbursal | `lms_disbursal` | — (REST + outbox handler) |
| lms.assetclassification | `cfg_asset_class_rule`, `cfg_provision_rate`, `lms_asset_classification`, `lms_provision` | — (EOD jobs + portfolio API) |
| lms.servicing | `lms_foreclosure_quote`, `lms_modification` | — (REST) |
| lms.closure | `lms_closure` | `ClosureApi` + LoanClosureJob |
| lms.collection | `cfg_collection_strategy`, `lms_collection_case`, `lms_collection_activity` | — (REST + EOD #8 allocation + EOD #11 ReminderJourneyJob; listens to communication events; payment-link webhook) |
| lms.reporting | `rpt_report_request`, `rpt_loan_snapshot` | `ReportDefinition` SPI (reads other modules' tables read-only) |
| platform.ai | `cfg_ai_feature`, `cfg_ai_feature_change`, `cfg_ai_global`, `ai_inference_log`, `ai_feedback`, `ai_model_registry`, `ai_feature_suspension` | `AiGateway` (see docs/AI.md) |
| lms.charges | `lms_charge` | `ChargeApi` (levy, open, pay) + PenalChargeJob |
| lms.repayment | `lms_receipt`, `lms_receipt_allocation`, `lms_receipt_reversal`, `lms_nach_presentation` | — (REST + MandatePresentationJob) |
| platform.notification | `ntf_notification`, `ntf_sms_queue` | `NotificationApi.sendSms` (DLT templates), `alertOps` |
| platform.communication | `com_journey`, `com_journey_step`, `com_frequency_cap`, `com_template`, `com_script`, `com_preference`, `com_pause`, `com_message`, `com_call`, `com_conversation`, `com_payment_link` | `CommunicationApi` (journey triggers, preferences, pauses); events `PromiseToPayCaptured`, `HumanContactRequested`, `CollectionDisputeRaised` (see docs/COMMUNICATION.md) |
| los.documentation | `los_kfs`, `los_esign`, `los_mandate` | `DocumentationApi` |
| los.predisbursal | — (uses sanction conditions) | `ApplicationReadyForDisbursalEvent` |
| los.credit | `los_consent`, `los_bureau_report`, `los_existing_obligation`, `los_collateral`, `los_eligibility`, `los_score_result`, `cfg_scorecard*` | — (REST only) |

Dependency direction is acyclic. Note how cycles were avoided: `UserContext`/`CurrentUser` live in
`common` (not `security`) so that `audit` does not depend on `security`, and `security` calls
`AuditApi` directly for login audit.

## 2. Layers inside every module (Blueprint 6.3)

```
web             controllers + request/response records. Validation annotations. No logic.
application     use-case services. @Transactional ONLY here. Audit + events published here.
domain          entities (no public setters), state machine, repositories (interfaces)
infrastructure  JDBC helpers, external adapters
api             the module's public contract
```

## 3. Request lifecycle

1. `TraceIdFilter` assigns/propagates `X-Trace-Id` (logs, audit rows and error bodies carry it).
2. Spring Security validates the JWT; authorities = the `perms` claim (`MODULE:ACTION`).
3. `@PreAuthorize("hasAuthority('LOS_APPLICATION:CREATE')")` on the controller.
4. Service checks **data scope** (branch subtree via `DataScopeService`) and business rules.
5. Entity changes; status changes only through `ApplicationStateMachine`.
6. `AuditApi.record(...)` in the **same transaction** (`Propagation.MANDATORY`).
7. Events are published; Spring Modulith's registry (`event_publication`) delivers them after commit.
8. `GlobalExceptionHandler` renders every error as the standard envelope (Blueprint 7.6).

## 4. Security model

* **Authentication:** local username/password (BCrypt-12) → access JWT (HS256, 15 min) + opaque refresh
  token (SHA-256 stored, rotated on every use; replaying a rotated token revokes all sessions).
  To move to Keycloak / bank IdP later, replace `JwtDecoder` with an issuer-based decoder and map the
  IdP's claims to `perms`; controllers do not change.
* **Lockout:** 5 failures → 30 min lock. Same message for unknown user / wrong password (no enumeration).
* **Password policy:** ≥8 chars, upper/lower/digit/special, 90-day expiry, last 5 not reusable.
  New and expired users get a token with **no permissions** until they change the password.
* **Authorisation:** permission strings in DB (`sec_role_permission`) → JWT. Data scope = user's
  branch + descendants (`DATA_SCOPE:ALL` for HO roles). `LOS_APPLICATION:VIEW` = own sourced only;
  `VIEW_BRANCH` = branch subtree. Out-of-scope records return 404, never 403 (no existence leak).
* **PII:** PAN and mobile AES-256-GCM encrypted (`EncryptedStringConverter`) + HMAC-SHA256 hash column
  for exact search. API responses and audit rows contain only masked values (`XXXXXX234F`).
  Aadhaar is never stored.
* **Database:** in UAT/prod the app connects as `lending_app` (DML only); Flyway runs as
  `lending_owner`. `afterMigrate.sql` revokes UPDATE/DELETE on audit tables from the app user.

## 5. Data conventions (Blueprint 8)

Table prefix per module · money `NUMERIC(18,2)` / `BigDecimal` via `Money` · rates `NUMERIC(9,6)` ·
UTC `timestamptz` · every table has audit columns + `version` (optimistic locking) ·
`SELECT … FOR UPDATE` for state-changing use-cases · FKs only within a module, cross-module = ID column.

## 6. LOS application state machine

Implemented exactly per Blueprint table 4.3 in `ApplicationStateMachine` and covered by 53 parameterised
tests. This phase drives: `DRAFT → SUBMITTED → KYC_PENDING`, and `any non-final → CANCELLED` (reason code
mandatory). Each transition writes `los_status_history` with user, time and **seconds spent in the
previous stage** (TAT, Blueprint 4.4). Later stages (KYC, credit, sanction) plug into the same machine.

## 7. KYC stage (LOS stage 2)

```
submit ──► ApplicationSubmittedEvent ──(after commit, async)──► los.kyc runs PAN for every applicant
officer runs PENNY_DROP / UPI_NAME / IFSC ──► IdentityVerificationPort ──► Verify Edge (or mock)
result ──► NameMatcher score ──► PASSED (>=90) | REVIEW (70-89 or provider ERROR) | FAILED
REVIEW / name-mismatch ──► checker decision (maker-checker: not the application's creator)
all required checks PASSED ──► complete: KYC_PENDING → KYC_VERIFIED → DOCS_PENDING
or reject (REJECTION reason) ──► REJECTED + ApplicationRejectedEvent (for customer communication)
```
Required checks per applicant role live in `cfg_kyc_requirement` (default: PRIMARY → PAN + PENNY_DROP,
CO_APPLICANT / GUARANTOR → PAN; a product can override). Re-running a check adds a row; the latest
row counts. See `docs/integrations/VERIFY_EDGE.md` for the adapter and mock data.

## 8. Document stage (LOS stage 3)

```
upload (DRAFT .. DOCS_PENDING) ─► size ≤ 10 MB ─► ClamAV INSTREAM (fail closed) ─► type by magic bytes
   ─► AES-256-GCM encrypted file under a random key ─► doc_document (sha256, status UPLOADED) ─► audit
review (DOCS_PENDING, reviewer ≠ uploader) ─► VERIFIED | REJECTED (reason required)
all mandatory checklist items VERIFIED ─► DOCS_PENDING → CREDIT_ASSESSMENT
download ─► scope check ─► decrypt ─► sha256 integrity check ─► attachment, no-store ─► DOWNLOAD audit
```
`platform.document` is generic (owner type + id); `los.documents` owns the checklist rules
(`cfg_document_checklist`: defaults for all products, product rows add to / override them).
A blocked malware upload is audited with `recordSecurityEvent` (own transaction), because the upload
itself rolls back. Files are never deleted; a rejected document is replaced by a new upload.
Aadhaar: only masked copies (`AADHAAR_MASKED`) are accepted as a document type (UIDAI rules).

## 9. Credit assessment (LOS stage 4)

```
consent (DPDP) ─► bureau pull per applicant ─► reuse a valid report of the same customer (no new paid call)
              └─ raw report AES-encrypted in storage, parsed summary in los_bureau_report.summary
bureau ACTIVE accounts ─► los_existing_obligation (analyst may exclude with a reason; audited)
income (income-considered applicants) + obligations + product max FOIR / LTV + collateral
   ─► EligibilityCalculator (FOIR, max EMI, reverse EMI, LTV cap, binding limit)   [golden-tested]
   ─► ScorecardEngine with the scorecard version effective today (cfg_scorecard*) [hand-computed tests]
   ─► los_eligibility (full calc snapshot) + los_score_result (version + breakdown)
complete ─► grade decision AUTO_REJECT → REJECTED (SCORECARD_REJECT) ; otherwise → UNDERWRITING
          refused if bureau / obligations / collateral changed after the last run (stale check)
```
Eligibility is computed at the product card rate; the score's risk premium gives the indicative ROI.
Final ROI and amount are set at sanction. Policy rules (hard rejects, deviations) are stage 5.

## 10. Underwriting and sanction (LOS stages 5–6)

```
credit complete ─► HARD_REJECT rules (platform.rules) ─► fail → REJECTED (rule's reason code)
UNDERWRITING: policy check (all rules, recorded with version + actual values)
   ─► failed DEVIATION rules → los_deviation (L1–L3) → analyst justifies → appraisal note → submit
   ─► deviations? DEVIATION_APPROVAL (task → lowest authority covering the max level)
          approve all → PENDING_SANCTION ; reject one → REJECTED (DEVIATION_REJECTED)
   ─► none: PENDING_SANCTION (task → lowest authority covering amount + approved level)
PENDING_SANCTION decision (maker / appraiser excluded; DelegationApi enforces amount + level):
   APPROVE   → los_sanction (amount, ROI ≥ card rate, tenure, EMI, processing fee + GST, conditions,
               valid till) → SANCTIONED + ApplicationSanctionedEvent
   REJECT    → REJECTED (reason code)          SEND_BACK → QUERY_RAISED → answer → UNDERWRITING / DOCS_PENDING
   RECOMMEND → task moves to the authority that can approve
SANCTIONED: revise → new sanction, old SUPERSEDED ; validity lapse (EOD) → EXPIRED
```
Rule expressions run in a locked-down SpEL context (no types, constructors, beans or method calls),
validated before saving; a rule that cannot be evaluated counts as failed (fail safe).

## 11. Documentation and handoff (LOS stages 7–8)

```
ApplicationSanctionedEvent ─► generate (templates/documents → PDF): sanction letter, KFS (APR = IRR×12 of
   net disbursed vs instalments; all-in cost; schedule), loan agreement → doc_document (SHA-256)
KFS shown (shown_at) ─► OTP by SMS (hash only stored; payload masked) ─► accept: time, IP, device
   SANCTIONED → CUSTOMER_ACCEPTED → DOCUMENTATION ; sanction ACTIVE → ACCEPTED
eSign (only after KFS acceptance) ─► ASP ─► callback (HMAC, idempotent, expiry) ─► signed PDF stored
   DOCUMENTATION → PRE_DISBURSAL_CHECK
mandate (e-NACH / UPI AutoPay) on the penny-drop-verified account (encrypted), limit default 2 × EMI
PRE_DISBURSAL_CHECK: sanction accepted · KFS accepted · agreement signed · mandate active ·
   borrower account verified · pre-disbursal conditions cleared  ─► ops (≠ maker) ─► READY_FOR_DISBURSAL
   + ApplicationReadyForDisbursalEvent (terms + references, no account numbers) + ops task
```
Dev/local only: `/api/v1/dev/sms/last` and `/api/v1/dev/esign/sign-callback` stand in for the customer's
phone and the eSign ASP; they are not loaded in uat/prod.

## 12. LMS core (Phase 4)

Dependency direction: **LMS → LOS only** (LMS consumes `ApplicationReadyForDisbursalEvent` and calls
`ApplicationApi.moveStage(... DISBURSED)`); LOS never references LMS, so there is no module cycle.

```
handoff event ─► lms_loan_account (CREATED, LN/<branch>/<year>/<seq>)
POST /disbursals (Idempotency-Key) ─► beneficiary re-verified (Verify Edge) ─► lms_disbursal INITIATED
   + int_outbox CBS_DISBURSE ── dispatcher (SKIP LOCKED, backoff, at-least-once) ──► CbsDisbursalHandler
   (idempotent): CBS account + payout (ref DSB-{id}) → UTR → ledger DISBURSAL / fee CHARGE+RECEIPT
   → GL (Dr loan, Cr payable / fee / GST) → schedule v1 (dated, BPI) → ACTIVE → LOS DISBURSED → SMS
EOD (ordered, per-loan transactions, advisory lock, restartable):
   #2 InstallmentDue: lms_installment_due + ledger EMI_DUE interest + GL (Dr int. receivable / Cr income)
   #4 InterestAccrual: P × ROI / 365 per day (idempotent per loan + date)
   #6 DPD: today − oldest unpaid due (> tolerance); ACTIVE ↔ OVERDUE; lms_dpd_history + bucket
   #9 SanctionExpiry (LOS) · roll business date (skips mst_holiday)
POST /receipts (Idempotency-Key, unique external ref): row lock on the loan → Appropriation → receipt +
   allocations → ledger RECEIPT entries → GL (Dr collections clearing / Cr interest, principal, excess)
Balances are always derived from the ledger (no balance column is ever updated).
```

## 13. Collections, charges, reversal, GL posting (Phase 4b)

```
EOD #3 MandatePresentationJob: due today + mandate → lms_nach_presentation (attempt 1) → NachPort
        bounced and presentation_date + represent-after-days ≤ today and attempt < max → attempt + 1
POST /lms/nach/responses (file / webhook / ops screen), idempotent per presentation:
        SUCCESS → receipt (mode NACH, key NACH-{id}, value date = presentation date)
        BOUNCED → BOUNCE_CHARGE (dedup BOUNCE:{id}) + SMS
EOD #5 PenalChargeJob: PENAL_CHARGE once per instalment on its first overdue day (dedup PENAL:{loan}:{no})
Charges: lms_charge + ledger CHARGE DR + GL (Dr charge receivable / Cr charge income [+ GST]);
        never capitalised; appropriated first
Reversal: maker request → checker (≠ maker) approve → ledger REVERSAL DR per allocation, instalment /
        charge paid restored, GL reversed, receipt REVERSED (system reversal for NACH returns)
EOD #10 GlPostingJob: unposted acc_gl_entry (value date ≤ today) aggregated by GL / branch / side →
        CbsPort.postJournal (batch GL-{date}, idempotent) → posted_to_cbs = true (column-level grant only)
```

## 14. Asset classification and provisioning (IRACP, Phase 5a)

```
EOD #7 AssetClassificationJob - one item per BORROWER (after DPD):
   AssetClassifier: DPD bands → STANDARD / SMA-0/1/2; any account ≥ 91 DPD → borrower NPA (earliest NPA
   date) → SUB_STANDARD / DOUBTFUL_1/2/3 by months since NPA; NPA borrower upgrades only when no account
   has arrears; LOSS only manual
   becoming NPA: unrealised interest (ledger INTEREST net) Dr interest income / Cr interest suspense
   while NPA: EMI interest demand Cr interest suspense; interest collected Dr suspense / Cr income
Month-end ProvisioningJob: exposure (principal outstanding) split secured (≤ collateral from LOS) /
   unsecured × cfg_provision_rate → lms_provision; movement Dr/Cr provision expense / reserve.
   Catch-up as of the previous month-end when that month-end had no EOD (holiday, upgrade, late start) -
   decision depends only on EOD history, so it is stable within a run and on restart.
GET /lms/portfolio/asset-quality: loans, principal, provision by class; gross NPA %.
Task queue (task 37): TaskQueueService on wf_task - queue by role (data scope + approver level), atomic claim / release /
reassign through conditional updates, audited as WF_TASK; /tasks/my hides tasks claimed by others. Maker-checker: MakerCheckerApi
is the single enforcement point (same user as maker and checker is refused and audited in its own transaction).
Backdated recompute (task 35): ReceiptService calls RecomputeApi after a receipt with a past value date or an approved
reversal. BackdatedRecomputeService (lms/recompute) runs in the same transaction: LoanAccountApi.rebuildHistory (pure
HistoryRebuilder over value-dated ledger facts: DPD history, accrual rows, current DPD), ChargeApi.reassessPenal, then
AssetQualityApi.classifyBorrower; the outcome is written to lms_recompute_run. Ledger, receipts, snapshots stay untouched.
Month-end interest GL (task 33; MonthEndApi decides the month-end: last calendar day, or a catch-up on the first EOD after
   a month-end with no EOD - the same rule as ProvisioningJob):
   #80 MonthEndAccrualGlJob - per loan (not NPA): interest accrued since the last due date, every calendar day, booked
        Dr INTEREST_ACCRUED / Cr INTEREST_INCOME at the month-end (lms_accrual_gl, one row per loan + month-end)
   #85 AccrualReversalJob - first EOD of the next month: the same amount reversed, because the EMI-due posting books the
        whole instalment interest; the loan ledger is never touched
   #118 RegulatoryReturnsJob - each active cfg_regulatory_return generated as an rpt_report_request for the month-end,
        run history in rpt_regulatory_return_run (CSV; XBRL / CIMS format adapter later); failure does not stop EOD
```

## 15. Prepayment, foreclosure, closure (Phase 5b)

```
quote (today): principal not due + dues + charges + principal × ROI × days(last due → today)/365
   + foreclosure charge (PERCENT of principal, + GST) − excess;  floating-rate + individual → no charge (RBI, in code)
foreclose (Idempotency-Key, quote of today, amount ≥ total):
   levy FORECLOSURE_CHARGE → receipt (standard appropriation; remainder → EXCESS)
   → ledger ACCRUAL interest DR (broken period) → settleFromExcess: EXCESS DR / INTEREST CR / PRINCIPAL CR (PREPAYMENT)
   → ClosureApi.close(FORECLOSED)
part-prepayment (no dues): PREPAYMENT_CHARGE on the amount prepaid → receipt → settle principal →
   new schedule version from the next unraised instalment (reduce EMI: same count, new EMI;
   reduce tenure: same EMI, n = ceil(ln(E/(E−Pr))/ln(1+r))) → lms_modification
close (EOD LoanClosureJob when everything is zero, or on foreclosure): CLOSED, NOC PDF, mandate cancel,
   DOCUMENT_RELEASE task (due +30 days; delay × ₹5,000 shown), EXCESS_REFUND task, SMS
```

## 16. Collections (Phase 5c)

```
EOD #8 CollectionAllocationJob (per loan): DPD > 0 → open case (bucket / channel from cfg_collection_strategy)
   assigned to the least-loaded active COLLECTION_AGENT whose branch subtree covers the loan;
   channel change → ESCALATION activity (+ LEGAL_REVIEW task for the manager at 90+);
   DPD back to 0 / loan closed → case CLOSED (PAID / LOAN_CLOSED); PTPs due today settled KEPT / BROKEN
Agents: /collections/my-cases and their own cases only (404 otherwise); no LMS_LOAN:VIEW;
   borrower mobile on the case view only, each view audited (CONTACT_VIEWED)
Guardrails (server side, Clock bean in Asia/Kolkata): CALL / VISIT / PTP / field receipt and reminder SMS only
   08:00–19:00 IST; max_contacts_per_day per bucket; reminders flagged at EOD, sent by a 10:00 IST scheduler
```

## 17. Restructuring, write-off, refunds (Phase 5d)

```
restructure (maker request with preview → checker approval, SANCTIONING_AUTHORITY):
   overdue interest: ledger RESTRUCTURE INTEREST CR / PRINCIPAL DR (GL Dr loan / Cr interest receivable)
   raised dues folded into the new terms (settled_by_restructure); charges stay due (never capitalised)
   schedule vN: M interest-only instalments (0–6), then EMIs on the new principal at the new ROI
   status RESTRUCTURED; standard account → SUB_STANDARD (RBI); monitoring until first EMI + 12 months:
   AssetClassifier blocks upgrade while monitoring even with no arrears
LOSS (maker-checker): asset class LOSS (sticky), 100% provision at month-end
write-off (maker-checker): ledger WRITE_OFF CR on principal / interest / charge; GL Dr provision reserve
   (up to provision held) + write-off expense, Dr interest suspense / Cr receivables; open charges WAIVED;
   status WRITTEN_OFF; collection case stays open (LEGAL); receipts → RECOVERY → Cr bad debts recovered
refund (closed loan, excess > 0): lms_refund + outbox CBS_REFUND → payout to the verified account
   (ref RFD-{id}, idempotent) → ledger REFUND (EXCESS DR) + GL → refund task closed
```

## 18. Reports (Phase 6a)

```
ReportDefinition beans (one per Blueprint 13.2 row) → ReportService
   preview: run now (small reports), audited VIEW_<code>
   request: rpt_report_request QUEUED → @Async execute → CSV (UTF-8 BOM, formula-injection guard) stored encrypted
            → READY → download by the requester (system files: anyone holding the report's permission), audited
EOD #12 ReportSnapshotJob: one set-based insert of every loan's status / class / DPD / bucket / balances / provision
   into rpt_loan_snapshot - portfolio, DPD-SMA, NPA movement and CIC read the snapshot, not OLTP
Month-end BureauReportingFileJob: CIC_FILE as of month-end (requested_by 0 = system)
Customer PDFs: GET /lms/loan-accounts/{id}/documents/SOA | INTEREST_CERTIFICATE (?fy=); NOC via /noc
Business-date reports filter on value / due dates; audit and agent-activity reports on wall-clock IST dates.
Exception to module boundaries: lms.reporting is a read model and may query other modules' tables (read-only);
point its datasource at a read replica in production.
```

## 19. EOD hardening (Phase 6b)

```
EodRunner: jobs in order; #1 EodPreCheckJob (integration module, owns int_outbox) fails if a CBS payout is
   PENDING; once it completes the day is LOCKED (bat_business_date.status = 'EOD', own transaction):
   BusinessDateService.requireOpen() refuses money postings (BAT-102), OutboxService pauses
   date rolls → CLOSED + next OPEN; failure → EodFailedEvent → notification: ops SMS + e-mail (any hour)
   POST /admin/eod/reopen {reason} → OPEN (audited) - runbook docs/runbooks/eod-failure.md
#11 NotificationJob → NotificationApi.queueSms (ntf_sms_queue) - replaced in 0.19 by ReminderJourneyJob (section 20);
   ntf_sms_queue remains for other window-bound SMS
#9 companion StaleDraftJob: DRAFT untouched for 30 days → CANCELLED (reason STALE_DRAFT, Blueprint 4.3)
Dependency note: batch → notification would close a cycle (notification → integration → batch), hence the event.
```

## 20. Communication layer (Blueprint 16.4 – 16.7, v0.19)

```
lms (facts)                          platform.communication                         providers (integration ports)
EOD #11 ReminderJourneyJob ──┐       journey/JourneyEngine ── com_message (QUEUED,  SmsPort (DLT) · WhatsAppPort ·
NACH bounce, disbursal,      ├─────► steps per trigger,       send_on, window,  ──►  EmailPort · PushPort · VoicePort ·
broken PTP, closure (events) ┘       conditions, dedupe key   expires_on)           PaymentLinkPort
                                     channel/MessageDispatcher: window · pause · opt-in / consent · caps ·
                                       approved template / script · grievance · 90+ DPD · AI switch (VOICE_AGENT)
                                       · fallback channel · PII-masked content
                                     conversation/ConversationService ◄── WhatsApp / voice webhooks (HMAC)
                                       intents (WHATSAPP_BOT or keywords) → pause / preference / events
lms.collection ◄── PromiseToPayCaptured · HumanContactRequested · CollectionDisputeRaised (sync listeners)
```

* Communication never depends on LMS: loans arrive as `CommunicationApi.LoanFacts` (built by
  `LoanAccountApi.communicationFacts`, risk signals added by collections) and outcomes leave as events.
* Event triggers run inside the caller's transaction (MANDATORY) and dispatch the loan's due messages after commit;
  EOD-generated messages are queued for the next morning; a scheduler (every 5 min) sends what is due. Each message is
  sent in its own transaction (a provider failure retries up to 3 times and never blocks the batch).
* Guardrail order at send time: expiry → window (step hours and the 08:00–19:00 hard limit) → pause → contact →
  channel eligibility (opt-in, consent, approved template / script, no bot at 90+ DPD) → frequency cap → send.
* Configuration changes (steps, caps) are validated against the same guardrails and audited; voice scripts are
  versioned and maker-checker approved.

