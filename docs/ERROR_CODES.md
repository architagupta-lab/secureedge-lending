# Error codes

Every error response uses the envelope from Blueprint 7.6 with `code` from this list and a `traceId`
to quote to support.

| Code | HTTP | Meaning |
|---|---|---|
| COMMON-400 | 400 | Request validation failed — see `errors[]` (field + message) |
| COMMON-401 | 401 | Not logged in or token expired (UI silently refreshes once) |
| COMMON-403 | 403 | Missing permission for this action |
| COMMON-404 | 404 | Unknown endpoint/resource |
| COMMON-409 | 409 | Record changed by another user (optimistic lock) — reload and retry |
| COMMON-500 | 500 | Unexpected error — check logs by traceId |
| RATE_LIMITED | 429 | Too many requests (nginx proxy) |
| SERVICE_UNAVAILABLE | 503 | API down or restarting (nginx proxy) |
| SEC-101 | 401 | Invalid username or password (also used for inactive users) |
| SEC-102 | 401 | Refresh token invalid / expired / replayed — log in again |
| SEC-103 | 401 | Account locked after repeated failures |
| SEC-105 | 401 | 2FA: verification code expired, already used or unknown - log in again |
| SEC-106 | 422 | 2FA applies but the user has no registered mobile number |
| SEC-107 | 401 | 2FA: incorrect verification code (attempts left in the message) |
| SEC-108 | 401 | 2FA: too many wrong codes - log in again |
| SEC-109 | 429 | 2FA: new code requested too many times - log in again |
| SEC-104 | 409 | Already logged in on the maximum number of devices (only with `on-limit=reject`) |
| SEC-403 | 403 | Branch outside the user's data scope |
| USR-101 | 422 | Username already exists |
| USR-102 | 422 | Unknown role |
| USR-103 | 422 | Password does not meet the policy |
| USR-104 | 422 | Password reused (last 5) |
| USR-105 | 422 | Current password incorrect |
| USR-106 | 422 | Unknown branch for user |
| USR-404 | 404 | User not found |
| MST-101 | 422 | Branch code already exists |
| MST-102 | 422 | Branch code/type cannot change |
| MST-103 | 422 | Branch cannot be its own parent |
| MST-104 | 422 | Head office cannot have a parent |
| MST-105 | 422 | Parent branch not found |
| MST-106 | 422 | Invalid parent type (BRANCH under RO/HO, RO under HO) |
| MST-404 | 404 | Unknown master type / branch |
| PRD-101 | 422 | A product version already starts on that date |
| PRD-102 | 422 | Product code / effective-from cannot change (create a new version) |
| PRD-103 | 422 | Min amount > max amount |
| PRD-104 | 422 | Min tenure > max tenure |
| PRD-105 | 422 | Invalid EMI rounding |
| PRD-106 | 422 | effectiveTo before effectiveFrom |
| PRD-107 | 422 | Secured products need a maximum LTV |
| PRD-404 | 404 | Product not found |
| CUS-404 | 404 | Customer not found |
| LOS-101 | 422 | Product not available on the business date |
| LOS-102 | 422 | Amount outside product min/max |
| LOS-103 | 422 | Tenure outside product min/max |
| LOS-104 | 422 | Duplicate: open application exists for this PAN + product |
| LOS-105 | 422 | Unknown branch |
| LOS-106 | 422 | Invalid loan purpose |
| LOS-107 | 422 | Invalid cancellation reason |
| LOS-108 | 422 | Incomplete: primary applicant employment/income missing at submit |
| LOS-109 | 422 | Applicant younger than 18 |
| LOS-110 | 422 | Only draft applications can be edited/submitted |
| LOS-111 | 422 | Primary applicant cannot be added/removed |
| LOS-112 | 422 | Person already on the application |
| LOS-113 | 422 | Applicant not on this application |
| LOS-120 | 422 | Status transition not allowed by the state machine |
| LOS-121 | 422 | KYC can only be completed while KYC pending |
| LOS-122 | 422 | Documents can only be completed in the documents stage |
| LOS-123 | 422 | Application is not in credit assessment |
| LOS-404 | 404 | Application not found (or outside data scope) |
| KYC-101 | 422 | KYC action outside the KYC_PENDING stage |
| KYC-102 | 422 | Applicant is not on this application |
| KYC-103 | 422 | Result cannot be overridden (e.g. NOT_FOUND / INVALID) — re-run the check |
| KYC-104 | 403 | Maker-checker: the application's creator cannot override its KYC results |
| KYC-105 | 422 | Required checks not passed (message lists which) |
| KYC-107 | 422 | AADHAAR_OTP is two steps: use /kyc/aadhaar-otp/request and /verify |
| KYC-108 | 422 | Not a valid Aadhaar number (12 digits, Verhoeff) |
| KYC-109 | 429 | Too many Aadhaar OTP requests for this applicant today |
| KYC-110 | 422 | Customer consent for Aadhaar authentication is required |
| KYC-111 | 422 | Aadhaar OTP request is already used, locked or expired: request a new OTP |
| KYC-112 | 422 | No CKYC hit to download for this applicant - run the CKYC search first |
| KYC-113 | 422 | Customer consent required to download the CKYC record |
| KYC-114 | 422 | No CKYC download OTP pending (not requested, used, locked or superseded) |
| KYC-115 | 422 | CKYC record not downloaded yet |
| KYC-116 | 422 | Customer has no PAN - CKYC cannot be searched |
| KYC-117 | 422 | CHEQUE_OCR needs the cheque image: use /kyc/cheque-ocr |
| KYC-118 | 422 | Cheque file missing, empty, over 5 MB, or not a JPEG / PNG / WEBP photo (PDF is not accepted) |
| KYC-106 | 422 | Account number / IFSC missing for PENNY_DROP / IFSC |
| KYC-404 | 404 | Verification not found |
| DOC-101 | 422 | Only PDF, JPG, PNG accepted (checked from file content, not the name) |
| DOC-102 | 422 / 413 | File empty or larger than 10 MB |
| DOC-103 | 422 | File failed the virus scan; not stored (attempt is audited) |
| DOC-104 | 503 | Virus scanner unavailable; upload refused (fail closed) — retry later |
| DOC-105 | 403 | Maker-checker: you uploaded this document; another officer must review it |
| DOC-106 | 422 | Document already verified / rejected |
| DOC-404 | 404 | Document not found (or belongs to another application) |
| LDOC-101 | 422 | Documents cannot be added at this stage |
| LDOC-102 | 422 | Unknown document type |
| LDOC-103 | 422 | Applicant is not on this application |
| LDOC-104 | 422 | Review / completion only in the documents stage |
| LDOC-105 | 422 | Mandatory documents not verified (message lists them) |
| LDOC-106 | 422 | A reason is required when rejecting a document |
| CRD-100 | 422 | Credit action not allowed at the current stage |
| CRD-101 | 422 | No customer consent for bureau pull (DPDP) — record consent first |
| CRD-102 | 422 | Reason (min 5 characters) required to exclude an obligation |
| CRD-103 | 422 | Collateral valuation date in the future |
| CRD-104 | 422 | Assessment inputs missing (message lists bureau / income / collateral gaps) |
| CRD-105 | 422 | Run eligibility and scorecard before sending on |
| CRD-106 | 422 | Inputs changed after the last assessment — run it again |
| CRD-107 | 422 | Applicant is not on this application |
| CRD-108 | 422 | Declared obligation: EMI must be more than zero, outstanding not negative |
| CRD-109 | 422 | Customer withdrew the credit-report consent (privacy register): record a new consent first |
| CRD-404 | 404 | Obligation not found |
| RUL-101 | 422 | Deviation rule needs a level 1–3 |
| RUL-102 | 422 | Hard-reject rule needs a rejection reason code |
| RUL-103 | 422 | Invalid rule expression (outside the allowed grammar or does not evaluate) |
| WF-101 | 403 | Beyond your delegation (amount or deviation level) — recommend to a higher authority |
| WF-102 | 422 | No authority in the delegation matrix can approve this amount / level |
| UW-100 | 422 | Underwriting action not allowed at the current stage |
| UW-101 | 422 | No credit assessment found |
| UW-102 | 422 | Recommended amount above requested or below product minimum |
| UW-103 | 422 | Recommended tenure outside product limits |
| UW-104 | 422 | Cannot submit: blockers listed (policy check, justification, appraisal note, hard rule) |
| UW-105 | 403 | Maker-checker: maker / appraising analyst cannot approve deviations |
| UW-106 | 422 | Deviation already decided |
| UW-404 | 404 | Deviation not found |
| SAN-100 | 422 | Sanction action not allowed at the current stage |
| SAN-101 | 422 | Amount above requested or below product minimum |
| SAN-102 | 422 | Tenure outside product limits |
| SAN-103 | 422 | Amount above eligibility without an approved WITHIN_ELIGIBILITY deviation |
| SAN-104 | 422 | ROI below the product card rate |
| SAN-105 | 422 | Case is within your powers — approve, reject or send back instead of recommending |
| SAN-106 | 422 | No active sanction to revise |
| SAN-107 | 403 | Maker-checker: maker / appraising analyst cannot decide the sanction |
| SAN-108 | 422 | Missing decision fields (amount / ROI / tenure / reason / query) |
| SAN-109 | 422 | Only an active sanction can be accepted |
| SAN-110 | 422 | Condition already cleared |
| DOCN-100 | 422 | Documents not generated yet / no current sanction |
| DOCN-101 | 422 | KFS already accepted or superseded |
| DOCN-102 | 422 | Show the KFS to the customer before requesting acceptance |
| DOCN-103 | 422 | OTP expired or not requested |
| DOCN-104 | 422 | Too many wrong OTPs — send a new one |
| DOCN-105 | 422 | Sanction validity has lapsed |
| DOCN-106 | 422 | Incorrect OTP (attempts counted) |
| DOCN-107 | 422 | KFS must be accepted before the agreement is signed |
| DOCN-108 | 401 / 400 | eSign callback signature invalid / malformed |
| DOCN-109 | 422 | Documentation action not allowed at the current stage |
| DOCN-110 | 422 | An active mandate already exists |
| DOCN-111 | 422 | No penny-drop-verified account for the borrower |
| DOCN-112 | 422 | Mandate limit below the EMI |
| DOCN-404 | 404 | Unknown eSign transaction |
| PDC-100 | 422 | Not in the pre-disbursal stage |
| PDC-101 | 422 | Not ready: failing checks listed |
| PDC-102 | 403 | Maker-checker: maker cannot release the case |
| BAT-101 | 409 | EOD already running on another node |
| LMS-404 | 404 | Loan not found (or outside your branches) |
| DSB-100 | 422 | Idempotency-Key header required |
| DSB-101 | 422 | Loan is not awaiting disbursal |
| DSB-102 | 422 | A disbursal is already in progress |
| DSB-103 | 422 | Amount outside the undisbursed balance / below upfront fees |
| DSB-104 | 422 | No verified bank account for the borrower |
| DSB-105 | 422 | Beneficiary re-verification failed - account no longer matches the borrower |
| RCP-100 | 422 | Idempotency-Key header required |
| RCP-101 | 422 | Receipts cannot be posted to a loan in this status |
| RCP-102 | 422 | Value date after the business date |
| RCP-103 | 422 | Duplicate external reference for this mode |
| RCP-104 | 422 | Only a successful receipt can be reversed |
| RCP-105 | 422 | Reversal already requested |
| RCP-106 | 422 | No pending reversal request |
| RCP-107 | 403 | Maker-checker: the requester cannot approve the reversal |
| RCP-404 | 404 | Receipt not found |
| NACH-101 | 422 | Response status must be SUCCESS or BOUNCED |
| NACH-404 | 404 | Unknown presentation |
| SRV-100 | 422 | Loan is not being serviced |
| SRV-101 | 422 | Quote not open for this loan |
| SRV-102 | 422 | Quote valid only on its date - take a fresh quote |
| SRV-103 | 422 | Amount less than the foreclosure amount |
| SRV-104 | 422 | Clear dues before a part-prepayment |
| SRV-105 | 422 | Amount clears the loan - use foreclosure |
| SRV-106 | 422 | Part-prepayment below one EMI |
| SRV-107 | 422 | Idempotency-Key required |
| SRV-404 | 404 | Quote not found |
| CLS-101 | 422 | Loan not closed or documents already released |
| CLS-404 | 404 | Loan is not closed (no NOC) |
| COL-101 | 422 | Recovery contact allowed only 08:00-19:00 IST (RBI) |
| COL-102 | 422 | Daily contact limit reached for this borrower |
| COL-103 | 422 | Promise needs a date and an amount |
| COL-104 | 422 | Not an active collection agent |
| COL-105 | 422 | Agent's branch does not cover the loan |
| COL-106 | 422 | Idempotency-Key required (field receipt) |
| COL-404 | 404 | Case not found (or not allocated to you) |
| SRV-108 | 422 | Loan cannot be restructured in its current status |
| SRV-109 | 422 | Interest-only months 0-6 and at least one amortising instalment |
| SRV-110 | 403 | Maker-checker: requester cannot approve the restructure |
| SRV-111 | 422 | Due date can change only on a regular loan with no dues |
| SRV-112 | 422 | The EMI day is already the requested day |
| SRV-113 | 422 | A due-date change is already pending for this loan |
| SRV-114 | 403 | Maker-checker: requester cannot decide the due-date change |
| SRV-115 | 422 | No future instalment left to move / reschedule |
| ROI-101 | 422 | Loan is not a floating-rate loan |
| ROI-102 | 422 | No approved benchmark rate in force on the business date |
| ROI-103 | 422 | No approved benchmark rate on the disbursal date - spread cannot be fixed |
| ROI-104 | 422 | EMI no longer covers the monthly interest - use CHANGE_EMI |
| ROI-105 | 422 | Tenure would pass the product maximum - use CHANGE_EMI |
| ROI-106 | 422 | Reset ROI would not be positive |
| BMR-101 | 422 | Benchmark rate must be between 0 and 30 percent |
| BMR-102 | 422 | The benchmark already has a rate from that date |
| BMR-103 | 403 | Maker-checker: maker cannot approve the rate |
| BMR-404 | 404 | No pending benchmark rate |
| CHT-101 | 422 | Charge type code must be 3-30 capital letters, digits, underscore |
| CHT-102 | 422 | Charge type name is required |
| CHT-103 | 422 | levyPoint must be DISBURSAL, DUE_DATE_CHANGE, DOCUMENT_ISSUE or MANUAL |
| CHT-104 | 422 | documentType / freePerYear only (and always) for DOCUMENT_ISSUE |
| CHT-105 | 422 | System charge: only name, description and GST default can change; cannot deactivate |
| CHT-106 | 422 | No active charge type to deactivate |
| CHT-107 | 422 | Charge type added / removed since the change was requested |
| CHT-108 | 422 | Another active charge type already covers this document |
| CHT-404 | 404 | Charge type not found |
| LANG-101 | 422 | language must be en (English) or hi (Hindi) |
| LANG-102 | 422 | Customer has accepted the KFS - language can no longer change |
| LGL-101 | 422 | Legal clause documentType must be LOAN_AGREEMENT or DP_NOTE |
| LGL-102 | 422 | Agreement and DP note clauses are English only (legal master) |
| LGL-103 | 422 | clauseNo out of range (agreement 7-99; 1-6 are printed from the sanction; DP note 1-99) |
| LGL-104 | 422 | Clause title (3-150) / body (20-4000) required |
| LGL-105 | 422 | legalRef (legal team approval reference) required; PLACEHOLDER is reserved |
| LGL-106 | 422 | Clause added / missing / already withdrawn since the change was requested |
| LGL-107 | 422 | The DP note must keep at least one clause |
| LGL-404 | 404 | Legal clause not found |
| PIN-101 | 422 | Pincode must be 6 digits and cannot start with 0 |
| PIN-102 | 422 | stateCode must be the 2-letter state code |
| PIN-103 | 422 | A negative-area change for this pincode is already pending |
| PIN-104 | 403 | Maker-checker: the requester cannot approve / reject the negative-area change |
| PIN-105 | 422 | Pincode is already (not) a negative area |
| PIN-106 | 422 | Negative-area change already decided |
| PIN-404 | 404 | Pincode / pincode change not found |
| IFSC-101 | 422 | Invalid IFSC format |
| IFSC-103 | 422 | IFSC not in the IFSC master or inactive (penny drop, branch setup) |
| IFSC-104 | 422 | IFSC search needs a bank and/or a city / branch |
| IFSC-404 | 404 | IFSC not found |
| ADDR-101 | 422 | Address type must be CURRENT, PERMANENT or OFFICE |
| ADDR-102 | 422 | Pincode not in the pincode master or inactive |
| ADDR-103 | 422 | Address line 1 required (3-200); line 2 max 200, landmark max 100 |
| ADDR-104 | 422 | Address locked: an application of the customer is between sanction and disbursal |
| ADDR-106 | 422 | Reason required when replacing an existing address |
| ADDR-404 | 404 | Customer has no address of that type |
| LOS-114 | 422 | Primary applicant's current address required before submission |
| LOS-115 | 422 | Negative-area pincode - new applications not accepted |
| LOS-116 | 422 | Pincode outside the bank's service area |
| PCH-107 | 422 | Product charge code is not an active charge in the charge master |
| CHG-101 | 422 | Charge cannot be raised by hand (not manual-allowed) |
| CHG-102 | 422 | Charge not configured for the loan's product |
| CHG-103 | 422 | Percentage charge needs baseAmount |
| CHG-104 | 422 | A request for this charge is already pending on the loan |
| CHG-105 | 403 | Maker-checker: requester cannot decide the charge |
| CHG-106 | 422 | Charges can be raised only on a serviced loan |
| CHG-404 | 404 | No pending charge request |
| DOC-101 | 422 | Documents cannot be issued for the loan's status |
| DOC-102 | 422 | NOC is issued only for a closed loan |
| WVR-101 | 422 | Charges can be waived only on a serviced loan |
| WVR-102 | 422 | Charge has nothing outstanding |
| WVR-103 | 422 | Waiver must be more than 0 and at most the outstanding |
| WVR-104 | 422 | A waiver request is already pending for this charge |
| WVR-105 | 403 | Maker-checker: requester cannot decide the waiver |
| WVR-106 | 422 | Charge outstanding fell after the request - reject and raise a new one |
| WVR-404 | 404 | Charge or pending waiver not found on this loan |
| NPA-101 | 422 | Only an NPA loan can be marked loss / written off |
| NPA-102 | 422 | Already classified as loss |
| NPA-103 | 403 | Maker-checker: requester cannot approve |
| NPA-404 | 404 | No pending NPA action |
| RFD-100 | 422 | Idempotency-Key required |
| RFD-101 | 422 | Excess is refunded after closure |
| RFD-102 | 422 | No excess to refund |
| RFD-103 | 422 | A refund is already in progress |
| RPT-101 | 403 | Not allowed to run this report |
| RPT-102 | 422 | Report file not ready (status shown) |
| RPT-103 | 422 | Document type must be SOA or INTEREST_CERTIFICATE (the NOC comes from /noc) |
| RPT-404 | 404 | Report / file not found |
| BAT-102 | 409 | End of day in progress - money postings refused until it completes |
| BAT-103 | 422 | Reopen needs a reason of at least 10 characters |
| BAT-104 | 422 | The business day is not locked |
| AI-101 | 422 | Invalid AI switch change (scope, threshold, hours, unknown product / branch / feature) |
| AI-102 | 422 | Model not APPROVED in the model registry |
| AI-103 | 403 | Maker-checker: the requester cannot approve an AI switch change |
| AI-104 | 422 | Kill switch needs a reason of at least 10 characters |
| AI-105 | 422 | Say why an AI result was edited or rejected |
| COM-100 | 422 | Invalid journey step / pause / preference (unknown trigger, channel, condition, times, DPD range, language) |
| COM-101 | 422 | Calls and reminder / recovery messages are allowed only between 08:00 and 19:00 IST |
| COM-102 | 422 | No bot calls beyond 90 DPD (legal / field recovery) |
| COM-103 | 422 | Template / script not approved (SMS needs a DLT id, WhatsApp a Meta template id, voice an approved script) |
| COM-104 | 422 | Recovery templates must carry the grievance officer (`{grievance}`) |
| COM-105 | 422 | Script rejected: no disclosure / opt-out / grievance, unknown placeholder or recovery-conduct breach |
| COM-106 | 422 | Only a PENDING script can be approved or rejected |
| COM-107 | 422 | Maker-checker: the author cannot approve their own script |
| COM-108 | 422 | WhatsApp opt-in needs its source |
| COM-109 | 422 | Frequency caps need per_day ≥ 1 and per_week ≥ per_day |
| COM-110 | 422 | Webhook signature invalid (WhatsApp, voice, payment link) |
| COM-111 | 422 | Malformed webhook body |
| COM-112 | 422 | Payment amount must be positive |
| COM-404 | 404 | Journey step / script / pause / call / payment link not found |
| AI-404 | 404 | No pending change / unknown inference |
| DOCN-113 | 422 | Documents do not match the sanction (AI sanction consistency check in AUTO) - regenerate before eSign |
| CFG-101 | 422 | Unknown config change type |
| CFG-102 | 409 | A change for this item is already pending |
| TSK-100 | 422 | Task queue: role missing, or assigned filter not ALL / UNASSIGNED / MINE |
| TSK-101 | 403 | You do not hold that role and have no TASK:VIEW_ALL |
| TSK-102 | 422 | Task is already closed |
| TSK-103 | 409 | Task was just claimed by someone else |
| TSK-104 | 409 | Task changed or closed while releasing / reassigning |
| TSK-105 | 403 | Only the assignee or a supervisor can release the task |
| TSK-106 | 422 | Reassign target unknown, inactive, without the role, level or branch of the task |
| TSK-404 | 404 | Task not found, or not in your queue |
| CFG-103 | 403 | Maker-checker: the requester cannot approve their own change |
| CFG-104 | 409 | Change request is not pending |
| CFG-105 | 422 | Reason must be 5 to 300 characters |
| CFG-106 | 422 | Rejection needs remarks |
| CFG-107 | 422 | Unknown status filter |
| CFG-404 | 404 | Config change request not found |
| PCH-101..106 | 422 | Product charge admin: code, calcType, value, amount limits, changed since request, deactivate non-active |
| CHK-101..105 | 422 | Document checklist admin: applicant role, document type, mandatory / sort order, changed since request, deactivate non-active |
| CHK-106 | 422 | Document checklist admin: unknown or inactive employment type |
| SCD-101..106 | 422 | Scorecard definition: code, parameters, weights (sum 100), bands, band coverage, grades |
| SCD-107 | 422 | Cannot deactivate the only active default scorecard |
| SCD-108 | 422 | New version must start today or later and after the latest version |
| SCD-109 | 422 | Unknown product |
| SCD-110 | 422 | Scorecard version already inactive |
| SCD-111 | 422 | Scorecard versions are immutable: request a new version |
| SCD-404 | 404 | Scorecard not found |
| DLG-101..111 | 422 | Delegation matrix admin: role, branch type, amount, level, rank, product, duplicate, ladder, last default rule, product change |
| DLG-404 | 404 | Delegation rule not found |
| RGR-101 | 422 | Regulatory return: asOf cannot be after the business date |
| RGR-102 | 422 | Regulatory return: no end-of-day portfolio snapshot on or before that date |
| RGR-103 | 422 | Regulatory return is switched off |
| RGR-404 | 404 | Unknown regulatory return |
| RCM-101 | 422 | Backdated recompute: fromDate must be before the business date |

## Privacy (DPDP)

| Code | HTTP | Meaning |
|---|---|---|
| PRV-101 | 422 | Privacy notice: effective date in the past, or Hindi title / text given without the other |
| PRV-102 | 422 | Unknown consent purpose |
| PRV-103 | 422 | Mode must be OTP, SIGNED_FORM or DIGITAL |
| PRV-104 | 422 | Consent already withdrawn, not withdrawable (needed for the loan), or no reason given |
| PRV-105 | 422 | Give the privacy notice (record the acknowledgement) before taking a consent |
| PRV-106 | 422 | Data request: unknown type / channel / decision, or reply under 10 characters |
| PRV-107 | 422 | Data request closed, not an access request, or data summary missing |
| PRV-108 | 422 | Part of the data summary could not be prepared |
| PRV-109 | 422 | The officer who logged the request cannot close it (maker-checker) |
| PRV-110 | 422 | Erasure refused: the data must still be kept (law / open business) - the message gives the date |
| PRV-111 | 403 | Completing an erasure request needs `PRIVACY:ERASE` |
| PRV-120 | 422 | Breach: unknown nature, or discovered in the future |
| PRV-121 | 422 | Breach: closed, already intimated, impact / measures missing for the report, or not reported before closing |
| PRV-404 | 404 | Notice, consent, request or breach not found |
