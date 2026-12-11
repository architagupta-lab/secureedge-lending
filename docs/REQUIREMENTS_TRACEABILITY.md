# Requirements traceability — Blueprint (28 Nov 2026) → code

Every requirement in the blueprint, one row each, with its status and evidence. **Update this file in
the same PR that changes a row's status.** Status: **Done** (built + tested), **Partial** (part built —
gap stated), **Not started**, **N/A** (out of scope by the blueprint) , **Decision** (waiting on bank / Tech Lead).

Summary is at the end. Evidence paths are relative to `src/main/java/in/secureedge/lending/` unless they
start with `src/`, `docs/`, `deploy/` or `web:` (= secureedge-lending-web repo).

## §1 Scope

| ID | Requirement | Status | Evidence / gap |
|---|---|---|---|
| 1.1 | LOS: application → sanction → documentation → handoff | Done (0.6) | all 8 stages built; DISBURSED is set by LMS disbursal (Phase 4) |
| 1.2 | LMS: schedule, accrual, collections, DPD/SMA/NPA, modifications, closure, NOC | Partial | Phase 4 core built (0.7): account, ledger, disbursal, schedule, EMI demand, accrual, receipts, DPD; Phase 5 items pending |
| 1.3 | Shared platform: users/roles, product & policy config, documents, notifications, audit, integrations, AI layer | Partial | users/roles, product, documents, audit, integration done; policy config, notifications, AI not started |
| 1.4 | FRMS, Open Edge, BC Edge, Mobile Banking, DPDP platform are separate products, API only | N/A | ADR 0001; DPDP consent recorded locally until the platform API is available (see 11.12) |

## §2 Capability → module mapping

| ID | Booklet capability | Status | Evidence / gap |
|---|---|---|---|
| 2.1 | Digital application (branch, BC, online) | Partial | `los/application`; channels BRANCH/BC/ONLINE stored; CUSTOMER self-service role has no permissions yet |
| 2.2 | Customer & bank verification via Verify Edge | Done | `los/kyc`, `platform/integration` (contract assumed: docs/integrations/VERIFY_EDGE.md) |
| 2.3 | Bureau pull, eligibility, configurable scorecards | Done (0.4) | `los/credit` (mock bureau; real bureau = decision 15.3c) |
| 2.4 | Rule-based underwriting, deviations, delegation of powers | Done (0.5) | `platform/rules`, `los/underwriting`, `platform/workflow` |
| 2.5 | Auto sanction letter, KFS, loan agreement | Done (0.6) | `los/documentation` + templates/documents (PDF, Noto Sans, hash) |
| 2.6 | Handoff to LMS & CBS | Partial | `ApplicationReadyForDisbursalEvent` published (no PII); LMS consumer + CBS posting in Phase 4 |
| 2.7 | Repayment schedule, interest accrual, EMI | Partial | dated schedule + BPI, EMI demand, daily accrual done (0.7); month-end accrual GL with next-month reversal done (task 33); NPA income reversal pending |
| 2.8 | NACH, UPI, CASA auto-debit, branch collection | Partial | receipts any mode (0.7); NACH / UPI AutoPay presentation, response ingestion, bounce + re-presentation (0.8, mock sponsor bank); CASA auto-debit pending |
| 2.9 | Overdue, DPD buckets, field collection | Done (0.11) | DPD + buckets, `lms.collection` cases, allocation, field receipts (web; BC Android app = decision 15.3g) |
| 2.10 | SMA/NPA tagging (IRACP) | Done (0.9) | `lms.assetclassification`, borrower level, EOD #7 |
| 2.11 | Prepayment, foreclosure, restructuring, rescheduling | Partial | part-prepayment, foreclosure (0.10), restructuring with maker-checker (0.12); floating-rate ROI reset and due-date change pending |
| 2.12 | Closure & NOC | Done (0.10) | `lms.closure`: EOD normal closure, foreclosure closure, NOC PDF, mandate cancel, refund + document-release tasks |
| 2.13 | Portfolio MIS, regulatory returns, CBS/GL | Partial | MIS, CIC file, CRILC data, GL posting done (0.13); RBI returns in XBRL / CIMS formats not built |
| 2.14 | Time-stamped decisions, audit-ready | Done | `platform/audit`, `los_status_history` |

## §3 Users, roles, permissions

| ID | Requirement | Status | Evidence / gap |
|---|---|---|---|
| 3.1 | 11 roles (CUSTOMER … AUDITOR) | Done | migration V202612010905 |
| 3.2 | Permission = MODULE:ACTION | Done | `sec_permission` |
| 3.3 | Role→permission in DB, never hardcoded | Done | `sec_role_permission`; new perms via new migrations |
| 3.4 | `@PreAuthorize(hasAuthority(...))` on controllers | Done | every controller |
| 3.5 | Branch scope checked in service (DataScopeService) | Done | `platform/security/api/DataScopeService` |
| 3.7 | Role task queue, claim / release / reassign; one central maker-checker rule | Done (task 37) | `TaskQueueService`, `/api/v1/tasks/queue`, `MakerCheckerApi` |
| 3.6 | Amount limits via DelegationService | Done (0.5) | `DelegationApi.assertCanApprove` (amount + deviation level) |
| 3.7 | Maker-checker: creator cannot approve | Partial | enforced in KYC override, document review, deviation decision, sanction (SAN-107 tested); checks live in each use-case, not one central workflow component |
| 3.8 | Every action audited | Done | `AuditApi` in every use-case |
| 3.9 | Role data scopes (own / branch / region / all) | Done | VIEW vs VIEW_BRANCH + branch subtree + DATA_SCOPE:ALL |
| 3.10 | Collection agent: allocated cases only | Done (0.11) | agents lose LMS_LOAN:VIEW; case endpoints return 404 for others' cases (tested) |

## §4 LOS functional flow

| ID | Requirement | Status | Evidence / gap |
|---|---|---|---|
| 4.1.1 | Capture: channel, product, applicant/co-applicant/guarantor, amount, tenure, purpose | Done | `los/application`; tests ApplicationApiIntegrationTest |
| 4.1.1a | Draft auto-save | Done | PUT /applications/{id}; web: LoanDetailsCard |
| 4.1.1b | Duplicate check (PAN + product + open application) | Done | LOS-104 |
| 4.1.2 | KYC: PAN, mobile→UPI, penny-drop, IFSC | Done | `los/kyc` |
| 4.1.2a | Aadhaar OTP / offline XML eKYC | Partial (task 39) | OTP flow + reference token on a mock adapter (`AadhaarPort`); real KUA/ASA adapter pending the licence; offline XML not built |
| 4.1.2b | CKYC search/download | Partial (task 40) | port + mock, search and OTP download; real CERSAI adapter pending |
| 4.1.2c | Penny-less / hybrid account verification | Partial | port method covers both; mock only |
| 4.1.2d | Cheque OCR | Done | `/kyc/cheque-ocr` + CHEQUE_OCR check; Verify Edge `POST /execute/document-ocr/cheque` (multipart, JPEG/PNG/WEBP ≤ 5 MB, PDF refused before the call); live use needs the Verify Edge IP whitelist |
| 4.1.2e | Every result in los_kyc_verification with link to raw response | Done | `int_log_id` → `int_api_log` |
| 4.1.3 | Documents per cfg_document_checklist; upload → virus scan → storage → verify/reject | Done | `los/documents`, `platform/document`; checklist rows per product, role and employment type (e.g. ITR only for SELF_EMPLOYED), maker-checker admin API |
| 4.1.3a | DMS storage | Done | `DocumentStoragePort`: encrypted filesystem (default) or S3 / S3-compatible bucket (`DOCUMENT_STORAGE_MODE=s3`, docs/integrations/S3_STORAGE.md); bank DMS adapter only if the bank asks |
| 4.1.4 | Bureau pull (CIBIL/Experian/Equifax/CRIF) + parsing (score, active loans, DPD, enquiries) | Partial (0.4) | port + mock + parser; real bureau adapter = decision |
| 4.1.4a | Income & obligation calculation | Done (0.4) | `los/credit` eligibility; bureau EMIs plus customer-declared EMIs the bureau does not show (`POST /credit/obligations`, audited, kept on bureau re-pull) |
| 4.1.4b | FOIR / LTV / eligible amount | Done (0.4) | `CreditCalculator` golden tests |
| 4.1.4c | DSCR (business loans) | Not started | MSME product not configured |
| 4.1.4d | Risk grade from configurable scorecard | Done (0.4) | `cfg_scorecard*`, `ScorecardEngine` |
| 4.1.5 | Policy rules → deviations (L1/L2/L3), appraisal note | Done (0.5) | 11 seeded rules, safe expression engine, `los_deviation`, `los_appraisal_note` |
| 4.1.6 | Sanction via delegation matrix; APPROVE/REJECT/SEND_BACK/RECOMMEND; terms locked | Done (0.5) | `los/sanction`; UnderwritingSanctionIntegrationTest |
| 4.1.7 | Sanction letter, KFS (APR), agreement, DP note, schedule of charges; eSign; pre-disbursal checklist | Done (bank inputs pending) | sanction letter, KFS (+ Hindi), agreement, DP note, schedule of charges, OTP acceptance, eSign pack, mandate, conditions; legal clauses maintained by admin API - the bank's approved legal text still to be loaded; eSign ASP and NACH sponsor bank on mocks until contracted |
| 4.1.8 | ApplicationReadyForDisbursalEvent → LMS; DISBURSED | Done | event → LMS loan account → disbursal through CBS outbox → application DISBURSED |
| 4.2 | ApplicationStatus enum (19 values) | Done | `ApplicationStatus` |
| 4.3 | Allowed transitions table | Done | `ApplicationStateMachine` + 53 tests |
| 4.4a | KFS shown before agreement; acceptance time, IP, device | Done (0.6) | shown_at required before OTP; eSign only after acceptance; ip/device stored (tested) |
| 4.4b | Re-sanction creates new record | Done (0.5) | `/sanction/revise` → previous SUPERSEDED (tested) |
| 4.4c | Bureau report reuse within validity | Done (0.4) | `BUREAU_VALIDITY_DAYS`, reuse test |
| 4.4d | TAT per stage (entered/exited) | Done | `stage_entered_at`, `stage_duration_seconds` |
| 4.4e | Rejection: reason code + communication to customer | Done | `CustomerDecisionNotifier`: rejection letter PDF (main reason from the reason master, grievance officer, RBI Ombudsman) stored on the application, SMS `APPLICATION_REJECTED`, e-mail with the letter; sanction SMS + e-mail with sanction letter and KFS |

## §5 LMS functional flow — all Not started (Phases 4–5)

| ID | Requirement | Status |
|---|---|---|
| 5.1.1 | Loan account setup, tranches, beneficiary re-verification, payout via CBS/NEFT/RTGS/IMPS, UTR, schedule, mandate activation | Partial | done (0.7) except pre-EMI interest demand on partially disbursed tranches; mandate carried from LOS |
| 5.1.2 | Servicing: EOD accrual, EMI demand, allocation, charges, SOA, interest certificate | Done (0.13) | + SOA and interest-certificate PDFs |
| 5.1.3 | Collections: NACH presentation, UPI AutoPay/collect, CASA, branch, online; bounce + retry | Partial | NACH / AutoPay presentation on due date, response ingestion, bounce charge + SMS, re-presentation after N days (0.8); UPI collect, CASA debit pending |
| 5.1.4 | DPD every EOD; buckets; strategy SMS → tele → field → legal | Done (0.11) | `cfg_collection_strategy`, EOD #8 allocation + escalation, legal-review task at 90+ |
| 5.1.5 | IRACP SMA-0/1/2, NPA sub-standard → D1/D2/D3 → loss; borrower level; upgrade on full clearance; provisioning | Done (0.12) | + manual LOSS marking (maker-checker), restructure downgrade and monitoring-period upgrade block |
| 5.1.6 | Part-prepay, foreclosure, restructuring, rescheduling, ROI reset, due-date change | Partial | part-prepay, foreclosure, restructuring (capitalised overdue interest, interest-only months, new ROI / tenure) done; ROI reset on benchmark change and due-date change pending |
| 5.1.7 | Closure, refund, NOC, mandate cancel, document release ≤ 30 days, bureau update | Partial | closure, NOC, mandate cancel, 30-day release tracking, excess refund payout via CBS outbox (0.12); CIC update with the Phase 6 monthly submission |
| 5.2 | LoanStatus and AssetClass enums | Done (0.9) | status NPA set / cleared by classification |
| 5.3 | Appropriation order (charges → overdue interest → overdue principal → current → excess) | Done (0.7) | `Appropriation` golden tests + lifecycle test |
| 5.4a | Immutable ledger, reversals only | Done (0.7) | `@Immutable` entity, no setters, DB revoke UPDATE/DELETE for the app role (afterMigrate) |
| 5.4b | Penal charges not capitalised | Done (0.8) | `lms_charge` separate from principal/interest; flat late-payment charge once per instalment; appropriated first |
| 5.4c | Backdated transactions recompute DPD/accrual/classification | Done (task 35) | `lms/recompute`: backdated receipt / reversal rewrites DPD history, accrual rows, penal charges and current classification from value-dated ledger facts; schedule-changed loans recorded UNSUPPORTED; GL true-up of already-posted month-end accrual flagged, not automatic |
| 5.4d | GL posting for every financial transaction, EOD reconciliation | Partial | balanced journals for disbursal, EMI demand, charges, receipts, reversals; EOD GlPostingJob to CBS (0.8); CBS ↔ LMS reconciliation report pending |
| 5.4e | BusinessDateService.today(), never LocalDate.now() | Done | ArchUnit rule; date rolled by EOD |

## §6 Architecture

| ID | Requirement | Status | Evidence / gap |
|---|---|---|---|
| 6.0 | One Spring Boot JAR, one DB, strict modules | Done | `ModularityTest` |
| 6.1 | Spring Modulith verify fails CI on boundary breach | Done | proven with a planted violation |
| 6.2a | Java 21, Spring Boot 3.x, Modulith | Done | pom.xml |
| 6.2b | Maven, wrapper committed | Done | mvnw |
| 6.2c | PostgreSQL 16 (Oracle 19c option) | Partial | PostgreSQL only; Oracle = decision 15.3a |
| 6.2d | Flyway `db/migration/<module>/V<yyyyMMddHHmm>__…` | Done | |
| 6.2e | Spring Data JPA + jOOQ/JdbcTemplate for reports | Partial | JPA + JdbcTemplate; jOOQ not added (reports not built) |
| 6.2f | BigDecimal money scale 2 | Done | `Money`, ArchUnit |
| 6.2g | Spring Security + OAuth2/JWT (Keycloak / bank IdP) | Partial | local JWT issuer; IdP switch documented (ADR 0003) |
| 6.2h | Spring Batch + ShedLock for EOD/BOD | Partial | DEVIATION: lightweight EodRunner with the same guarantees (ordered, per-item transactions, restartable, idempotent per date, PostgreSQL advisory lock as ShedLock); Tech Lead to confirm or ask for Spring Batch |
| 6.2i | Workflow: state machine + task table (Flowable optional) | Done (0.5) | `ApplicationStateMachine` + `wf_task` work queue; BPMN = decision 15.3d |
| 6.2j | Rules: Easy Rules / table-driven DSL, versioned | Done (0.5) | `cfg_policy_rule` + `SafeExpressionEvaluator` (locked-down SpEL; injection tests) |
| 6.2k | Templates → PDF (OpenHTMLtoPDF), MinIO/S3/DMS, hash | Partial | Thymeleaf → OpenHTMLtoPDF with embedded font + SHA-256 done; S3/DMS adapter pending |
| 6.2l | Cache: Redis / Caffeine | Not started | masters read from DB each time |
| 6.2m | Spring events + transactional outbox | Done (0.7) | Modulith events + `int_outbox` dispatcher (SKIP LOCKED, backoff, at-least-once, idempotent handlers) |
| 6.2n | springdoc, Swagger only non-prod | Done | prod profile disables |
| 6.2o | SLF4J JSON logs, Micrometer/Prometheus/Grafana, PII masking | Partial | JSON logs in UAT / prod (one object per line, traceId) and PII masking of every message and stack trace (0.15); Prometheus endpoint; Grafana dashboards not built |
| 6.2p | Separate SPA, JSON only | Done | web repo |
| 6.2q | JUnit 5, Mockito, Testcontainers, ArchUnit, RestAssured | Done | (MockMvc used instead of RestAssured) |
| 6.3 | Layering web → application → domain ← infrastructure | Done | ArchUnit rules |
| 6.4a | Sync calls via other module's `api` only | Done | Modulith |
| 6.4b | Events with @ApplicationModuleListener | Done | `ApplicationSubmittedListener` |
| 6.4c | External systems only via integration adapters (+ outbox where retry needed) | Done (0.7) | CBS payout via outbox |
| 6.4d | No cross-module JPA relations | Done | IDs only |

## §7 Structure and coding rules

| ID | Requirement | Status | Evidence / gap |
|---|---|---|---|
| 7.1 | Repository layout (docker/, docs/adr, docs/api, docs/runbooks, config/) | Partial | docs/api export and config/checkstyle not yet; runbook is DEPLOYMENT.md |
| 7.2 | Module template, only `api` exposed (@NamedInterface) | Done | |
| 7.3 | Naming conventions | Done | |
| 7.4.1 | Money BigDecimal HALF_UP scale 2, rates scale 6, no double | Done | |
| 7.4.2 | Business date; timestamps UTC, IST in UI | Done | web: format.js |
| 7.4.3 | @Transactional only on application services | Done | ArchUnit |
| 7.4.4 | No entities in APIs (DTOs) | Done | |
| 7.4.5 | Bean Validation + business validation | Done | |
| 7.4.6 | BusinessException + GlobalExceptionHandler; no empty catch | Done | |
| 7.4.7 | @Version everywhere; FOR UPDATE where parallel updates | Done | |
| 7.4.8 | Idempotency-Key on financial POSTs | Done (0.7) | disbursal + receipt (replay returns the original; tested) |
| 7.4.9 | Audit columns; soft delete only where required | Done | AuditableEntity |
| 7.4.10 | PII masked in logs; Aadhaar never stored | Done (0.15) | Logback converters replace %m / %wEx: PAN, Aadhaar, mobile, account numbers, e-mail, secrets masked in every line incl. library messages; verified live on the app's appender and by scanning a full test-run log (0 leaks); Aadhaar never stored |
| 7.4.11 | Config not code | Done | products, checklists, KYC requirements, scorecards in DB |
| 7.4.12 | traceId MDC; masking filter on body logging | Done (0.15) | traceId in every line / JSON field; there is no request-body logging, and any that is added is masked by the same converters |
| 7.4.13 | Timeouts, retry, circuit breaker, int_api_log | Done (task 45) | timeouts, retry (Verify Edge; e-mail is re-queued by the dispatcher) and int_api_log as before; Resilience4j circuit breaker (`ExternalCallGuard`) now on Verify Edge (one breaker per API), SMTP e-mail and ClamAV; settings `secureedge.integration.circuit-breaker.*`; any new real adapter must use the guard |
| 7.4.14 | Unit + integration tests; golden data for calculators | Done | EMI, name match, credit golden CSVs |
| 7.4.15 | Google style/Checkstyle; Lombok limited | Done (0.17) | focused Checkstyle gate (config/checkstyle.xml: defects and coding rules - empty catch, equals/hashCode, String ==, braces, star / unused imports, no System.out / printStackTrace since they bypass PII masking); full Google formatting style not imposed |
| 7.6 | Standard API response envelope | Done | `ApiResponse` |
| 7.7 | Git workflow, CI gates (build, tests, Modulith, Checkstyle, SpotBugs, OWASP) | Done (0.17) | `mvn verify` = Checkstyle (validate) + tests + Modulith / ArchUnit + JaCoCo + SpotBugs with FindSecBugs (0 findings; reviewed exclusions in config/spotbugs-exclude.xml); OWASP dependency check in CI fails on CVSS ≥ 7 (runs once the NVD_API_KEY repository secret is set, see docs/CONFIGURATION.md) |

## §8 Database

| ID | Requirement | Status | Evidence / gap |
|---|---|---|---|
| 8.1a | sec_*, mst_branch, mst_reason_code, mst_holiday, mst_pincode, mst_ifsc | Done | mst_holiday added (0.7); mst_pincode, mst_ifsc, cus_address added (task 38) |
| 8.1b | cfg_loan_product (versioned) | Done | |
| 8.1c | cfg_product_charge | Partial | processing fee, penal and bounce charges (0.8); foreclosure / part-prepayment / document charges pending |
| 8.1d | cfg_document_checklist | Done | |
| 8.1e | cfg_policy_rule | Done (0.5) | |
| 8.1f | cfg_scorecard / _param / _band | Done (0.4) | + `cfg_scorecard_grade` |
| 8.1g | cfg_delegation_matrix | Done (0.5) | BRANCH 5L/L1 · RO 25L/L2 · HO 5Cr/L3 (dev values) |
| 8.1h | cfg_dpd_bucket, cfg_asset_class_rule, cfg_provision_rate | Done (0.9) | seeded with Blueprint values (confirm with the bank's policy) |
| 8.1i | cus_customer (encrypted PAN), cus_address, cus_kyc_document | Partial | cus_address, cus_kyc_document not created |
| 8.1j | doc_document | Done | |
| 8.1k | wf_task | Done (0.5) | |
| 8.1l | ntf_notification | Done (0.6) | SMS with DLT template ids; OTP masked in stored payload; e-mail / WhatsApp / push / voice through the communication layer (0.19: com_message, com_call) |
| 8.1m | aud_audit_log, aud_login_log | Done | |
| 8.1n | int_outbox, int_api_log | Done (0.7) | |
| 8.1o | bat_business_date, bat_job_run, bat_job_error | Done (0.7) | |
| 8.2 | LOS tables | Done (0.6) | all blueprint LOS tables incl. los_kfs, los_mandate (+ los_esign, los_query, los_consent) |
| 8.3 | LMS tables | Done (0.11) | all Blueprint 8.3 groups incl. collection case / activity; restructure-specific tables come with restructuring |
| 8.4a | FKs only within module | Done | |
| 8.4b | Unique application_no / loan_no / receipt_no / external_ref | Partial | application_no done |
| 8.4c | Indexes on work-queue columns | Done | |
| 8.4d | PAN/account/mobile AES-256 + hash column | Done | |
| 8.4e | Partition ledger/accrual/dpd/audit tables | Not started | |
| 8.4f | Schema only via Flyway | Done | `ddl-auto: validate` |

## §9 API specification

| ID | Endpoint group | Status | Evidence / gap |
|---|---|---|---|
| 9.0 | REST/JSON /api/v1, JWT, X-Trace-Id, paging, OpenAPI | Partial | all done except committed OpenAPI export in docs/api |
| 9.1a | /auth/login, refresh, logout | Done | |
| 9.1b | /admin/users, /admin/roles | Done | API only (UI not built) |
| 9.1c | /admin/products, /charges, /checklist | Done | products, product charges, checklist (incl. `?employmentType=`) - maker-checker |
| 9.1d | /admin/policy-rules, /scorecards, /delegation-matrix | Partial | policy-rules (list + new version) done; scorecards and delegation matrix maintained by migration |
| 9.1e | /masters/{type} | Done | |
| 9.1f | /tasks/my, /tasks/queue | Done | /tasks/my (role + level + data scope) and /tasks/queue (task 32) |
| 9.1g | /documents upload/download | Done | under /los/applications/{id}/documents |
| 9.1h | /audit | Done | |
| 9.1i | /customers/search, /customers/{id} | Done | |
| 9.2a | applications CRUD, applicants, submit, list, 360 | Done | |
| 9.2b | /kyc/{checkType}; /kyc/aadhaar-otp/verify | Done (mock provider) | /kyc/aadhaar-otp/request + /verify (task 39), /kyc/cheque-ocr, /kyc/ckyc; Aadhaar on a mock until the KUA/ASA licence |
| 9.2c | /documents/{docId}/verify | Done | |
| 9.2d | /bureau-pull, /eligibility | Done (0.4) | |
| 9.2e | /policy-check, /appraisal, /deviations/{id}/decision, /decision | Done (0.5) | + /deviations/{id}/justification, /underwriting/submit, /sanction/revise, /query/resolve |
| 9.2f | /kfs, /kfs/accept, /esign/*, /mandate, /conditions/*, /ready-for-disbursal | Done (0.6) | + /kfs/shown, /kfs/otp, /documentation/generate, /pre-disbursal |
| 9.2g | /cancel | Done | |
| 9.2h | /emi-calculator (public) | Done | |
| 9.3 | All LMS APIs | Partial | + /documents/{type} (SOA, INTEREST_CERTIFICATE) and /reports (0.13); ROI reset, due-date change, waiver pending |

## §10 Core business logic

| ID | Requirement | Status | Evidence / gap |
|---|---|---|---|
| 10.1a | EMI reducing balance + rounding per product | Done | golden tests |
| 10.1b | Last-instalment rounding adjustment | Done (0.6) | `ScheduleCalculator` (golden tests incl. 240 months) |
| 10.1c | Flat-rate EMI + APR on reducing basis for KFS | Partial | APR (IRR × 12) done and golden-tested; flat-rate products not built |
| 10.1d | Broken-period interest | Not started | |
| 10.2 | Schedule generation, ACTUAL_365 / 30_360, versioned | Partial | dated schedule with BPI, stored versioned (0.7, golden); day-count variants pending |
| 10.3 | Daily accrual, month-end GL, NPA income reversal | Partial | daily accrual; NPA income reversal to suspense, NPA interest to suspense, cash-basis recognition (0.9); month-end accrual GL (booked at month-end, reversed next month) done (task 33) |
| 10.4 | DPD calculation with tolerance | Done (0.7) | oldest unpaid due above tolerance; DPD 0 on due date (tested) |
| 10.5 | IRACP classification table (config) | Done (0.9) | `AssetClassifier` (table-driven, boundary tests) + IRACP lifecycle test |
| 10.6 | FOIR, max EMI, reverse EMI eligible amount, secured min(…), LTV | Done (0.4) | `CreditCalculator`; gold LTV cap / HL slabs via product config only |
| 10.7 | Scorecard: params → points → weighted total → grade → decision; versioned | Done (0.4) | |
| 10.8 | Policy rules expression + severity, PolicyContext, versioned | Done (0.5) | `CreditApi.policyContext`, `RulesApi.evaluate`; hard rejects at credit completion (table 4.3) |
| 10.9 | Delegation approver resolution | Done (0.5) | lowest sufficient authority → task routing; RECOMMEND escalates |
| 10.10 | Foreclosure quote | Done (0.10) | `ForeclosureCalculator` (golden; RBI floating-rate waiver in code); stored quote valid on its date only |

## §11 Integrations

| ID | System | Status | Evidence / gap |
|---|---|---|---|
| 11.1 | Verify Edge (PAN, UPI, penny drop, IFSC) | Done (live switch pending) | real contract (docs/integrations/VERIFY_EDGE.md): PAN Plus + UTI fallback, UPI directory + up to 3 VPAs, penny drop, IFSC, cheque OCR; `VERIFY_EDGE_MODE=http` after the server IP is whitelisted |
| 11.2 | Aadhaar eKYC/OTP | Partial (task 39) | `AadhaarPort` + OTP flow on a mock; real KUA/ASA adapter after the licence; offline XML not built |
| 11.3 | CKYC | Partial (task 40) | port + mock; real CERSAI adapter pending |
| 11.4 | Credit bureau | Partial (0.4) | port + mock + reuse; real adapter + monthly submission file not built |
| 11.5 | CBS | Partial | port + mock (idempotent on reference) via outbox; real adapter = decision 15.3b |
| 11.6 | NPCI eNACH / NACH | Partial | registration (0.6), presentation + response ingestion + re-presentation (0.8) through `NachPort` (mock); sponsor-bank file formats pending; late return after a SUCCESS response (reversal + re-presentation) not handled |
| 11.7 | UPI AutoPay / collect | Partial | mandate registration via same port (mock); execution + webhooks with LMS |
| 11.8 | Payment gateway | Not started | |
| 11.9 | eSign ASP | Partial | port + mock ASP, HMAC-verified idempotent callback, expiry; real ASP adapter pending |
| 11.10 | SMS / Email / WhatsApp | Done (0.19) | SmsPort (DLT), EmailPort with attachments, WhatsAppPort (Meta templates + 24 h session text, signed webhook), PushPort, VoicePort, PaymentLinkPort - mock adapters in dev, `none` in prod until the bank's providers are wired (channel skipped / fallback used) |
| 11.11 | DMS / object storage | Done | encrypted filesystem or S3 / S3-compatible (`S3StorageAdapter`) |
| 11.12 | FRMS screening | Partial (task 41) | `FrmsPort` + mock, FRMS check after submission, fail-open/closed by config; real FRMS API pending |
| 11.13 | DPDP consent platform: block bureau pull without consent | Done (Consent Manager pending) | `platform/privacy` (docs/DPDP.md): notice, per-purpose consent with withdrawal (blocks the bureau pull), data requests, retention and erasure, breach register, log retention; Consent Manager integration after the bank's choice |
| 11.14 | Antivirus (ClamAV) | Done | real-engine tests |
| 11.r1 | Port + adapter + mock per system | Done | for Verify Edge, bureau, ClamAV, storage |
| 11.r2 | Vendor DTOs never leave adapter | Done | |
| 11.r3 | int_api_log masked + metric | Done | |
| 11.r4 | Credentials in Vault / env; mTLS where required | Partial | env vars; mTLS when vendor requires |
| 11.r5 | Outbox for side-effect calls | Done (0.7) | |
| 11.r6 | Webhooks: signature, idempotent | Done (0.6) | eSign callback (HMAC, duplicate-safe, tested); UPI/PG webhooks with LMS |
| 11.h | LOS → LMS → CBS handoff sequence | Partial | handoff event → loan account → CBS account + payout (outbox) → UTR → schedule → LOS DISBURSED done; GL sync to CBS pending |

## §12 Security, audit, compliance

| ID | Requirement | Status | Evidence / gap |
|---|---|---|---|
| 12.1a | OAuth2/OIDC IdP, 15-min tokens, refresh rotation | Partial | local issuer; rotation done |
| 12.1b | 2FA for staff | Done (task 42) | SMS OTP after password, off by default (`TWO_FACTOR_ENABLED`); TwoFactorIntegrationTest; IdP / TOTP can replace later |
| 12.1c | Password policy (8 chars, complexity, 90 days, last 5, lock after 5) | Done | |
| 12.1d | Restrict concurrent logins; 15-min idle; revoke on logout | Done (task 42) | `sec_session`: limit (default 1, evict-oldest / reject), 15-min idle, revoke on logout; SessionLimitIntegrationTest |
| 12.1e | RBAC + data scope + amount limit + maker-checker | Done (0.5) | |
| 12.1f | OWASP: validation, parameterised SQL, headers, rate limiting | Done | nginx + Spring headers |
| 12.1g | File upload: whitelist, size, ClamAV, random key, no public URL | Done | |
| 12.1h | Secrets out of repo; gitleaks in CI | Done (task 43) | env/.env 600; CI job `secret-scan` runs gitleaks over the full history on every push/PR and fails on a finding (`.gitleaks.toml`, pinned + checksum-verified binary) |
| 12.1i | TLS 1.2+, AES-256 PII, encrypted backups | Done | GPG optional for backups |
| 12.1j | VAPT before release | Decision | process item, DEPLOYMENT checklist |
| 12.2a | Audit: entity, action, old→new, user, role, IP, device, time, traceId | Done (task 44) | `aud_audit_log.role` (not null) filled on every record: the user's role codes, SYSTEM for jobs/unauthenticated events; shown in the audit API and the AUDIT_ACTIVITY report |
| 12.2b | Audit append-only at DB level | Done | afterMigrate.sql, tested |
| 12.2c | Login, failed logins, privilege and config changes audited | Done | |
| 12.2d | Reports & downloads audited | Done (0.13) | report views, file requests and downloads audited; AUDIT_ACTIVITY report |
| 12.2e | Retention 8–10 years configurable | Done (task 44) | `secureedge.audit.retention.years` (default 10, below 8 refuses to start); monthly archive job exports rows older than `archive-after-months` to checksummed gzip files (`aud_archive_run`); purge past retention is a DBA step, `deploy/db/audit-purge.sql`. Bank to confirm the retention period and the archive storage |
| 12.3 | Regulatory checklist (KFS, digital lending, penal charges, IRACP, foreclosure, document release, FPC, KYC, CIC reporting, DPDP, Aadhaar, data localisation) | Partial | KYC/CKYC partial, Aadhaar rule done, DPDP consent for bureau done, data localisation = deployment; rest with their modules |

## §13 Batch and reports

| ID | Requirement | Status |
|---|---|---|
| 13.1 | 13 EOD jobs in order, restartable, idempotent, ShedLock, bat_job_run/error, alerts | Partial | all 13 jobs (0.14: #1 EodPreCheckJob with day lock, #9 + stale drafts, #11 NotificationJob, replaced in 0.19 by ReminderJourneyJob - the 16.4 journey); restart-safe; failure alerts by SMS + e-mail; runbook docs/runbooks/eod-failure.md. Open: #3 presentation lead days (presents on the due date), Spring Batch vs EodRunner decision (6.2h) |
| 13.1b | Month-end and year-end jobs | Partial | ProvisioningJob (0.9), BureauReportingFileJob (0.13); MonthEndAccrualGlJob + AccrualReversalJob (the blueprint InterestGlCapitalisationJob) and RegulatoryReturnsJob (CSV; XBRL / CIMS formats wait for the bank) done in task 33; year-end bulk interest certificates: N6 InterestCertificateJob (written and tested with mocks and one loan; not yet run through a real 31 March EOD) |
| 13.1c | Business date roll respecting holidays | Done (0.7) | mst_holiday |
| 13.2 | Blueprint 13.2 reports (14 lines), async heavy reports | Done (0.13) | `lms.reporting`: APPLICATION_PIPELINE, SANCTION_REGISTER, DEVIATION_REPORT, DISBURSAL_REGISTER, DCB, DPD_SMA, NPA_MOVEMENT, PROVISIONING, PORTFOLIO, NACH, COLLECTION_AGENT, CIC_FILE + CRILC_SMA, AUDIT_ACTIVITY; SOA / interest certificate / NOC PDFs; preview + async CSV + audited download; daily snapshot table |
| 13.2b | Excel / PDF output for heavy reports | Partial | CSV (UTF-8 BOM, opens in Excel, formula-injection guard); native .xlsx and report-level PDF not built |

## §14 Testing, environments, deployment

| ID | Requirement | Status | Evidence / gap |
|---|---|---|---|
| 14.0 | Coverage 90% financial core / 75% rest (JaCoCo gate) | Done (0.15) | `mvn verify` fails below 75% line coverage overall or 90% in any financial-core package (finance, money, loan account, repayment, charges, IRACP). At 0.15: 90.7% overall, core 93–97% |
| 14.1 | Unit, golden, module integration, architecture, API tests | Done | |
| 14.1b | Contract tests per vendor (WireMock) | Partial | real HTTP stub for Verify Edge; others with their adapters |
| 14.1c | Batch, performance (EOD 1 lakh loans, p95 < 500 ms), security (ZAP), UAT | Partial | EOD at 1 lakh loans measured (0.16): ordinary 7.0 / due day 14.1 / worst-case month-end 15.7 min on a 2-CPU sandbox vs 2 h target - harness `EodPerformanceTest`, docs/PERFORMANCE.md. API p95 load test, ZAP scan, UAT pending; API load test (task 46): Gatling scripts in `perf/gatling` (p95 < 500 ms assertion per request type), first local run 5,003 requests / 50 users, p95 22 ms, 0 failures; OWASP ZAP script `scripts/zap-scan.sh` + manual workflow `security-scan` written but NOT yet run (needs Docker and a UAT server); load test at UAT scale and the ZAP run are still to do |
| 14.2 | Must-have scenarios (12 groups) | Partial | LOS done; LMS: disbursal, DPD, receipts, NACH, reversal, GL, IRACP, provisioning, prepayment, foreclosure, closure + refund, collections, restructure (downgrade + monitoring), LOSS, write-off + recovery (0.12); backdated recompute and EOD performance pending |
| 14.3 | Environments local/dev/qa/uat/pre-prod/prod; masked data only | Partial | profiles local/dev/uat/prod |
| 14.4a | CI pipeline + Docker image + registry | Partial | GitHub Actions; SonarQube not wired |
| 14.4b | 2+ nodes, LB, DB replica, DR | Partial | documented; single-server compose provided |
| 14.4c | Flyway at start or release step; backward-compatible migrations | Done | |
| 14.4d | Monitoring: health, Prometheus, Grafana dashboards, alerting, central logs | Done (written, not run on a monitoring server) | Task 47: `OperationalMetrics`, `deploy/monitoring` (Prometheus, 15 alert rules, Alertmanager, Grafana dashboard); central logs not covered |

## §15 Roadmap, DoD, decisions

| ID | Requirement | Status | Evidence |
|---|---|---|---|
| 15.1 | Phase 0 foundation | Done | |
| 15.1b | Phase 1 product & policy config | Partial | products, checklist, scorecard, policy rules, delegation, processing fee done; admin APIs for scorecard/delegation/charges pending |
| 15.1c | Phase 2 LOS core | Done (0.5) | capture, KYC, documents, credit, underwriting, deviations, sanction |
| 15.1d | Phase 3 LOS documentation & handoff | Done (0.6) | templates, KFS acceptance, eSign, mandate, pre-disbursal, handoff event (providers mocked) |
| 15.1f | Phase 5 asset quality & servicing | Done (0.12) | IRACP + provisioning, LOSS + write-off, prepayment, foreclosure, restructuring, closure + NOC + refund, collections; open: ROI reset, due-date change (call recording: 0.19) |
| 15.1e | Phase 4 LMS core | Done (0.8) | account, ledger, disbursal, schedule, receipts + reversal, NACH, charges, EOD (due, presentation, accrual, penal, DPD, GL posting); open: pre-EMI interest on tranches, CBS reconciliation report |
| 15.2 | Definition of Done checklist | Done | docs/DEVELOPER_GUIDE.md |
| 15.3a | Database: PostgreSQL vs Oracle | Decision | built on PostgreSQL |
| 15.3b | Which CBS and integration mode | Decision | |
| 15.3c | Which bureau(s) and order | Decision | mock bureau until decided |
| 15.3d | Custom state machine vs BPMN | Decision | custom in use |
| 15.3e | First products to go live | Decision | PL / HL / Gold seeded for dev |
| 15.3f | Migrate existing loan book? | Decision | |
| 15.3g | Angular or React; BC Android app? | Decision | React built; web is mobile-responsive |

## §16 AI layer — Not started (Phase A begins with Phase 1 per §16.9)

| ID | Requirement | Status |
|---|---|---|
| 16.1 | Feature switch model (OFF/SHADOW/ASSIST/AUTO, scope levels, settings, maker-checker, kill switch, consent) | Done (0.18) | `platform.ai`: switch resolution channel > branch/region > product > global, threshold, provider/model, cost limit, allowed hours, languages, fallback; maker-checker (AI-103); kill switch; DPDP consent for customer-facing features; admin screen |
| 16.2 | 18 LOS AI features (classification, OCR, tamper, face match, name match, statement analysis, GST/ITR, bureau summary, ML score, fraud, field photo, collateral, appraisal draft, deviation explainer, consistency check, KFS explainer, readiness check, assistant) | Partial | #15 sanction consistency before eSign (0.18, rules model); the rest need vendor models (rule-based fallbacks exist for name matching and checklist) |
| 16.3 | 17 LMS AI features | Partial (0.19) | wired with rule baselines in the RULES provider: EMI_REMINDER_ORCHESTRATION (send hour), VOICE_AGENT (switch / consent / ASSIST hand-off around the voice provider), WHATSAPP_BOT (intents, injection guard -> human), NACH_BOUNCE_PREDICTION (HIGH_RISK steps), CALL_MONITORING (conduct flags); the other 12 need vendor models |
| 16.4 | Reminder & collection journey | Done (0.19) | `platform.communication` + seeded STANDARD journey covering every row: disbursal (SMS + WhatsApp + e-mail with KFS copy), due-7 (WhatsApp, SMS fallback, balance nudge for auto-debit), due-3 (WhatsApp + e-mail with UPI link, voice bot if high bounce-risk), due-1 (SMS + push if high risk), due day (NACH presentation, no message), bounce (SMS + WhatsApp UPI link + voice bot PTP capture), DPD 1-30 (voice bot + WhatsApp every 3 days, weekly SMS, tele-caller on broken PTP), 31-60 (tele-calling + bot), 61-90 (field visit + reminders), 90+ (legal / field, no bot calls), closure (SMS + WhatsApp + e-mail NOC, document-return reminder, feedback). EOD #11 ReminderJourneyJob; event triggers from disbursal, NACH bounce, broken PTP, closure; UPI payment links with receipt webhook; journey / cap / script admin screen; loan Communication tab |
| 16.5 | Communication guardrails (8 am–7 pm, recording, disclosures, caps, DLT, opt-out, consent) | Done (0.19) | calls and reminders only 08:00–19:00 IST (hard limit in dispatch and in step validation COM-101); recordings kept `recording-retention-days` (180, confirm with compliance) then deleted by EOD; grievance officer on every recovery SMS / WhatsApp / e-mail / script (COM-104); voice scripts start with the automated-call disclosure, offer AGENT / STOP CALLS, conduct-checked (COM-105) and maker-checker approved (COM-107); call transcripts checked for threats / third-party contact (flag + ops alert); frequency caps per customer per day / week; SMS only DLT templates; WhatsApp only with recorded opt-in and Meta template ids outside the 24 h session; e-mail unsubscribe link (signed) for non-mandatory mail; "talk to a human" / "stop calls" / dispute / complaint honoured any time (pause + task); AI voice / bot only with DPDP AI consent; stored content PII-masked |
| 16.6 | AI architecture: platform/ai, AiGateway, fallback signal | Done (0.18) | `AiGateway`, `AiFeature` (all 35), `AiResult`, `AiProvider` SPI, built-in RULES provider; communication module `platform.communication` with journey / channel / conversation packages (0.19) |
| 16.7 | AI data model | Partial (0.18) | cfg_ai_feature, ai_inference_log, ai_feedback, ai_model_registry (+ change, global, suspension tables); com_journey, com_journey_step, com_message, com_call (+ com_template, com_script, com_preference, com_pause, com_conversation, com_payment_link, com_frequency_cap) (0.19) |
| 16.8 | AI governance release blockers | Partial (0.18) | human-in-the-loop (AI only recommends / blocks e-sign), reasons on every result, audit of model + prompt version + masked input, PII masking / Aadhaar never sent, prompt-injection check, automatic OFF on error rate / cost; fairness testing and drift monitoring need ML models |
| 16.9 | Rollout phases A–F | Partial | Phase A foundation done (0.18) incl. admin screen; Phase B started (#15); Phase C communication layer and rule baselines done (0.19) - vendor voice / WhatsApp / LLM providers plug in as adapters; D–F need vendor providers / data |

## Verification at v0.19.0

239 backend tests, 0 failures (1 skipped: ClamAV absent); Checkstyle 0, SpotBugs 0, JaCoCo gates met (88.2% lines).
`CommunicationJourneyIntegrationTest` covers the 16.4 / 16.5 behaviour end to end (disbursal welcome with KFS, opt-in,
bounce journey with UPI link and voice bot, voice callback with PTP and conduct flag, WhatsApp bot intents and injection
guard, pause / resolve, 08:00–19:00, caps, payment-link receipt, unsubscribe, 90+ DPD, recording retention, config
guardrails, script maker-checker). Browser test `e2e/e2e-communication.mjs` passed 9/9 against a local backend.

## Verification at v0.18.0

235 backend tests; all gates green (Checkstyle, JaCoCo, SpotBugs 0); AI gateway behaviour test (modes, scope
precedence, maker-checker, hours, consent, injection, masking, auto-OFF, kill switch, feedback) and sanction
consistency on real generated documents.
loans within target (docs/PERFORMANCE.md).
receipt guard / reversal edge cases (charge and NPA-income reversal) and admin configuration (products, branches,
masters, policy rules, users).

## Summary (v0.18.0)

| Section | Done | Partial | Not started |
|---|---|---|---|
| LOS stages 1–4 (capture, KYC, documents, credit) | most rows | Aadhaar/CKYC/OCR, DSCR, real bureau | — |
| LOS stages 5–6 (underwriting, sanction) | most rows | central maker-checker component, admin APIs for delegation/scorecards | — |
| LOS stages 7–8 (documentation, KFS, eSign, mandate, pre-disbursal, handoff) | most rows | DP note / schedule of charges docs, real eSign / NACH / SMS providers | — |
| LMS Phase 4 (account, ledger, disbursal, schedule, receipts, reversal, NACH, charges, EOD, GL posting) | most rows | tranche pre-EMI interest, backdated recompute, CBS reconciliation, real sponsor-bank / CBS adapters | — |
| LMS Phase 5: IRACP + provisioning | most rows | manual LOSS marking | — |
| LMS Phase 5: prepayment, foreclosure, closure + NOC | most rows | refund payout, CIC update | — |
| LMS Phase 5: collections + communication journeys (0.19) | most rows | real WhatsApp / voice / payment-link providers | — |
| LMS Phase 5: restructure, LOSS, write-off, refund | most rows | ROI reset, due-date change | — |
| Phase 6 reports | most rows | .xlsx / report PDFs, RBI return formats | — |
| Phase 6 hardening, performance; AI layer (§16) | — | — | all |
| Platform & security | most rows | IdP/2FA, outbox, workflow tasks, caching, logging format | notifications, AI |

**LOS, LMS, reports and the full EOD sequence are built.** Next (Phase 6 hardening): React Router 7 upgrade
(npm advisories), EOD
API load test (p95 < 500 ms) → then the **AI layer** (§16, OFF by default).
