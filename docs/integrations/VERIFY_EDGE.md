# Verify Edge integration

Port: `platform.integration.api.IdentityVerificationPort` · Adapters: `VerifyEdgeHttpAdapter` (real),
`MockVerifyEdgeAdapter` (default outside prod) · Selected by `VERIFY_EDGE_MODE` (`mock` | `http`).

## HTTP contract (from https://verify.secureedge.in/docs, Dec 2026)

Base URL `https://verify.secureedge.in/api/v1/platform`. Every call is `POST` with JSON and the headers
`client-id` and `x-api-key` (both from the Verify Edge dashboard -> Account -> API Keys). Env:
`VERIFY_EDGE_MODE=http`, `VERIFY_EDGE_BASE_URL`, `VERIFY_EDGE_CLIENT_ID`, `VERIFY_EDGE_API_KEY`.
The calling machine's public IP must be whitelisted in the dashboard (one IP per account).

| Port method | Verify Edge API | Request | Used from the response |
|---|---|---|---|
| `verifyPan` | `/execute/pan-plus` | `{pan_number}` | `data.name`, `data.pan_status` |
| `verifyPan` (fallback when PAN Plus is down) | `/execute/uti-pan-verification` | `{pan_number, cardName, dob}` | `data.pan_status`, `data.name_match`, `data.dob_match` |
| `mobileToUpiName` | `/execute/contact-upi-directory`, then `/execute/upi-verification` per VPA (max 3) | `{mobile_number}`, `{vpa}` | `data.upi_list[]`, then `data.name`, `data.is_valid` |
| `verifyBankAccount` | `/execute/bank-account-verification` (penny drop) | `{account_number, ifsc, name}` | `data.name_at_bank` or `data.beneficiary_name`; `data.account_exists` or `data.active` |
| `lookupIfsc` | `/execute/ifsc-lookup` | `{ifsc}` | `data.bank`, `data.branch` |
| `ocrCheque` | `/execute/document-ocr/cheque` | multipart, field `cheque_image` (JPEG / JPG / PNG / WEBP, max 5 MB) | `data.account_number`, `data.ifsc` or `data.ifsc_code`, `data.payee_name` or `data.account_holder`, `data.cheque_number` |

Envelope: `status` `TXN` -> VERIFIED · `NOT_FOUND` (status or sub_code) -> NOT_FOUND · `ERR` -> ERROR.
`transaction_id` is stored as the vendor reference.

**PAN fallback.** PAN Plus returns the registered name. If PAN Plus is down (timeout, 5xx, 429 or `ERR`
after the retries), the UTI API is called. UTI returns only match flags: a name match returns the
applicant's own name (KYC scores 100), a mismatch returns no name (KYC scores 0 -> FAILED, overridable).
NOT_FOUND or a rejected PAN from PAN Plus is final; the fallback is only for outages. A `pan_status`
containing INVALID / DEACTIVATED / DELETED / FAKE -> INVALID.

**HTTP errors.** 404 -> NOT_FOUND; 400 for bad input -> INVALID; 401/403 (our credentials), 429 (busy,
retried) and "insufficient balance" -> ERROR, so the applicant goes to manual REVIEW instead of failing
for our own problem.

**Cost.** Each call is billed (e.g. penny drop about Rs 1.85, IFSC Rs 0.30). The UPI check costs one
directory call plus one verification per VPA tried.

**Cheque OCR.** `POST /api/v1/los/applications/{id}/kyc/cheque-ocr` (multipart: `applicantId`, `file`). The photo is
checked before any call: JPEG / PNG / WEBP up to 5 MB, a PDF is refused (KYC-118) because the vendor rejects it and
every call is billed. The image goes to Verify Edge and is neither stored nor logged (`int_api_log` keeps only its
size). The account number (encrypted) and IFSC read are kept on the check; the holder name is scored against the
applicant. A read without a valid account number (9-18 digits) or IFSC is not a pass: the check goes to REVIEW and
the officer enters the bank details by hand (then penny drop). The response is read in both shapes seen so far
(documented: `ifsc`, `payee_name`; live sample: `ifsc_code`, `account_holder`).

Not wired yet: DigiLocker E-Aadhaar (3 steps).

## Behaviour (implemented and tested)

* Timeouts: connect 5 s, read 30 s. Retries: 2 extra attempts on network error / timeout / 5xx / 429,
  linear backoff. Other 4xx are not retried (see HTTP errors above).
* After the last failure → `ERROR`; the KYC module turns that into **REVIEW** (manual verification
  by an officer), as required by Blueprint §11 ("on failure create manual verification task").
* Every attempt → `int_api_log` (masked request/response, HTTP status, latency, traceId, reference
  `<applicationNo>/<applicantId>/<checkType>`), in its own transaction so it survives rollbacks.
  Metric: `integration_call_seconds{system,endpoint,status}`.
* PAN, mobile, account and Aadhaar-like values are masked by `PayloadMasker` before logging.
* `prod` profile defaults to `http`; without `VERIFY_EDGE_BASE_URL` the app refuses to start
  (verified), so production can never silently run on the mock.

## Mock test data (dev / UAT without vendor)

Outcome is chosen by the **last four digits** (PAN digits 6–9, mobile, account number):

| Digits | Result | Effect in KYC |
|---|---|---|
| `0000` | NOT_FOUND | FAILED, cannot be overridden |
| `9999` | ERROR (simulated outage) | REVIEW (manual verification) |
| `1111` | VERIFIED, name as initial + surname | partial name match → REVIEW |
| `2222` | VERIFIED, a different person's name | name mismatch → FAILED (overridable) |
| other | VERIFIED, exact name | PASSED |

IFSC: invalid format → INVALID; first four letters map to a bank name (SBIN, HDFC, ICIC, PUNB, BARB, UTIB, CNRB, SEDG).
