# Verify Edge integration

Port: `platform.integration.api.IdentityVerificationPort` · Adapters: `VerifyEdgeHttpAdapter` (real),
`MockVerifyEdgeAdapter` (default outside prod) · Selected by `VERIFY_EDGE_MODE` (`mock` | `http`).

## ⚠ The HTTP contract below is ASSUMED — confirm with the Verify Edge team

The real Verify Edge API specification was not available when this adapter was written. Paths and
field names are a reasonable guess. When the spec is confirmed, change **only** the paths and the
`map(...)` method in `VerifyEdgeHttpAdapter`; retries, timeouts, masking, logging and the port stay.
`VerifyEdgeHttpAdapterTest` (real local HTTP server) must keep passing.

| Port method | Assumed request | Assumed response |
|---|---|---|
| `verifyPan` | `POST /pan/verify` `{pan, name, dob, referenceId}` | `{status, registeredName, txnId}` |
| `mobileToUpiName` | `POST /upi/mobile-lookup` `{mobile, referenceId}` | `{status, upiName, txnId}` |
| `verifyBankAccount` | `POST /bank-account/verify` `{accountNumber, ifsc, name, referenceId}` | `{status, accountHolderName, txnId}` |
| `lookupIfsc` | `GET /ifsc/{ifsc}` | `{status, bank, branch}` |

`status`: `VALID/ACTIVE/SUCCESS/VERIFIED` → VERIFIED · `NOT_FOUND/NO_RECORD` → NOT_FOUND ·
`INVALID/INACTIVE/CLOSED` → INVALID · anything else → ERROR. Auth header `X-Api-Key`.

## Behaviour (implemented and tested)

* Timeouts: connect 5 s, read 30 s. Retries: 2 extra attempts on network error / timeout / 5xx,
  linear backoff. 4xx is a definitive answer (no retry): 404 → NOT_FOUND, other 4xx → INVALID.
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
