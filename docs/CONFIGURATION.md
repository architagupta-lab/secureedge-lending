# Configuration

Profiles: `local` (default; dev keys, seed data, Swagger) · `dev` (seed data, Swagger, keys from env) ·
`uat` (no seed, Swagger) · `prod` (no seed, no Swagger). Select with `SPRING_PROFILES_ACTIVE`.

| Variable | Required in | Default | Purpose |
|---|---|---|---|
| `DB_URL` | all | `jdbc:postgresql://localhost:5432/lending` | JDBC URL |
| `DB_USERNAME` / `DB_PASSWORD` | all | `lending` / (`lending` in local) | application DB user (DML only in prod) |
| `SPRING_FLYWAY_USER` / `SPRING_FLYWAY_PASSWORD` | uat, prod | datasource user | schema-owner user that runs migrations. **Do not set to empty.** |
| `DB_POOL_SIZE` | – | 20 | Hikari max pool |
| `PII_ENCRYPTION_KEY` | dev, uat, prod | dev key in local | Base64 32-byte AES key. **Losing it = losing PII.** |
| `PII_HASH_KEY` | dev, uat, prod | dev key in local | Base64 ≥32-byte HMAC key for PAN/mobile search |
| `JWT_SECRET` | dev, uat, prod | dev key in local | Base64 ≥32-byte HS256 key. Rotating it logs everyone out |
| `JWT_ISSUER` | – | `secureedge-lending` | `iss` claim |
| `MAX_CONCURRENT_SESSIONS` | – | `1` | Logins one user may hold at once (0 = no limit) |
| `TWO_FACTOR_ENABLED` | – | `false` | SMS OTP after the password for staff (every user it applies to needs a registered mobile) |
| `SESSION_ON_LIMIT` | – | `evict-oldest` | At the limit: `evict-oldest` ends the oldest session, `reject` refuses the new login |
| `CORS_ALLOWED_ORIGINS` | if UI on another origin | `http://localhost:5173` in local | comma-separated |
| `VERIFY_EDGE_MODE` | prod (`http`) | `mock` (prod: `http`) | `mock` or `http`; prod refuses to start in http mode without a base URL |
| `VERIFY_EDGE_BASE_URL` | prod | – | Verify Edge API base URL |
| `VERIFY_EDGE_API_KEY` | prod | – | sent as `X-Api-Key` |
| `ANTIVIRUS_MODE` | – | `clamav` (prod: always) | `none` only on laptops without clamd (still blocks EICAR) |
| `CLAMAV_HOST` / `CLAMAV_PORT` | – | `localhost` / 3310 | clamd TCP endpoint (`clamav` container in the stack) |
| `DOCUMENT_STORAGE_DIR` | prod | `./data/documents` (image: `/var/lib/secureedge/documents`) | encrypted document files — back up with the DB |
| `DOCUMENT_STORAGE_MODE` | – | `filesystem` | `s3` = documents in an S3 / S3-compatible bucket (docs/integrations/S3_STORAGE.md) |
| `S3_BUCKET` / `S3_REGION` | when `s3` | – / `ap-south-1` | bucket must exist; checked at start-up |
| `S3_ENDPOINT` / `S3_PATH_STYLE` | – | empty / `false` | set both for an S3-compatible store (MinIO, SeaweedFS, Ceph, bank object storage) |
| `S3_ACCESS_KEY` / `S3_SECRET_KEY` | – | empty = IAM role | never commit |
| `S3_PREFIX` / `S3_FALLBACK_TO_DIRECTORY` | – | `documents/` / `false` | fallback reads not-yet-copied documents from `DOCUMENT_STORAGE_DIR` |
| `BUREAU_MODE` | – | `mock` (prod: `none`) | `none` = every pull returns ERROR until a real bureau adapter exists (bank decision) |
| `BUREAU_VALIDITY_DAYS` | – | 30 | a report younger than this is reused instead of pulled again |
| `SMS_MODE` | – | `mock` | `http` = real SMS through msg24x7 (see docs/integrations/SMS.md) |
| `SMS_CLIENT_ID` / `SMS_API_KEY` | when `SMS_MODE=http` | – | msg24x7 Developer API page; never commit |
| `SMS_SENDER_ID` / `SMS_ENTITY_ID` | when `SMS_MODE=http` | `SECFTD` / – | DLT header and Principal Entity Id |
| `GRIEVANCE_OFFICER` / `GRIEVANCE_PHONE` / `GRIEVANCE_EMAIL` in SMS | – | – | each at most 30 characters (one DLT variable each) |
| `ESIGN_MODE` / `MANDATE_MODE` | – | `mock` | real provider adapters are added per bank (eSign ASP, sponsor-bank e-NACH) |
| `ESIGN_CALLBACK_SECRET` | uat, prod | dev value | shared HMAC secret for eSign callbacks |
| `BANK_NAME`, `BANK_ADDRESS`, `GRIEVANCE_OFFICER`, `GRIEVANCE_PHONE`, `GRIEVANCE_EMAIL` | uat, prod | placeholders | printed on KFS / letters (mandatory per RBI) |
| `CBS_MODE` | – | `mock` | real CBS adapter per bank (decision 15.3b) |
| `NACH_MODE` | – | `mock` | sponsor-bank NACH / AutoPay adapter per bank |
| `SERVER_PORT` | – | 8080 | HTTP port |
| `MANAGEMENT_SERVER_PORT` | – | empty (same port) | separate internal port for actuator; the monitoring add-on sets 9091 and Prometheus scrapes `/actuator/prometheus` there without a token |
| `GRAFANA_ADMIN_PASSWORD`, `PROMETHEUS_RETENTION` | prod (monitoring add-on) | – / 30d | Grafana admin password (required); metrics retention |
| `FLYWAY_ENABLED` | – | true | set false if migrations run as a separate release step |
| `JAVA_OPTS` | – | `-XX:MaxRAMPercentage=75 …` | JVM flags (container) |

Generate keys: `openssl rand -base64 32`. The deploy script `deploy/scripts/generate-secrets.sh` does
all of this and writes `deploy/.env` with mode 600.

Uploads: `secureedge.documents.max-size-bytes` (10 MB) must stay ≤ `spring.servlet.multipart.max-file-size`
and below nginx `client_max_body_size` (12m). Documents are encrypted with `PII_ENCRYPTION_KEY`.

LMS: `secureedge.lms.emi-day` (5; 29–31 = month end), `secureedge.lms.dpd-tolerance` (₹100),
`secureedge.lms.nach.represent-after-days` (3), `secureedge.lms.nach.max-attempts` (2),
charges in `cfg_product_charge` (PENAL_CHARGE / BOUNCE_CHARGE; `gst_applicable` off until the bank's tax
team confirms the GST treatment of penal / bounce charges),
`secureedge.outbox.poll-interval` (2s). GL codes: table `acc_gl_code` (logical account → bank GL code)
must be set to the bank's chart of accounts before UAT. Holidays: table `mst_holiday`.

Servicing: `FORECLOSURE_CHARGE` / `PREPAYMENT_CHARGE` rows in `cfg_product_charge` (percent; ignored for
floating-rate products - RBI), `secureedge.lms.document-release-days` (30),
`secureedge.lms.document-release-penalty-per-day` (₹5,000 - RBI compensation for late release).

Collections: `cfg_collection_strategy` (bucket → channel, reminder template, max contacts / day),
`secureedge.collection.window-start` / `window-end` (08:00 / 19:00 IST - RBI), `secureedge.collection.reminder-cron`.

Logging: `logback-spring.xml` - readable lines in local / dev, one JSON object per line in `uat` / `prod`. PII masking is
always on and is not configurable. Ship stdout to the bank's log platform (ELK / Loki / Splunk); `traceId` matches the
`Ref` shown to users on errors.

EOD / notifications: `OPS_ALERT_MOBILES`, `OPS_ALERT_EMAILS` (comma separated; EOD failure alerts),
`EMAIL_MODE` (mock until the bank's SMTP relay adapter is configured),
`secureedge.notification.window-start` / `window-end` (08:00 / 19:00 IST - customer SMS from EOD are queued and
sent only inside this window), `secureedge.notification.dispatch-cron`, `secureedge.los.draft-expiry-days` (30).

Communication (Blueprint 16.4 – 16.7, docs/COMMUNICATION.md): journeys, frequency caps, templates and voice scripts are
data (Administration → Communication). Properties: `secureedge.communication.dispatch-cron` (every 5 min),
`CALL_RECORDING_RETENTION_DAYS` (180 - confirm with compliance), `PUBLIC_BASE_URL` (unsubscribe links),
`payment-link-validity-days` (3), `voice-disclosure`, `voice-opt-out`. Providers: `WHATSAPP_MODE`, `VOICE_MODE`,
`PUSH_MODE`, `PAYMENT_LINK_MODE` (`mock` in dev; `none` by default in prod - the channel is skipped or its fallback used),
webhook secrets `WHATSAPP_CALLBACK_SECRET`, `VOICE_CALLBACK_SECRET`, `PAYMENT_LINK_CALLBACK_SECRET`,
`PAYMENT_LINK_VPA`. Grievance officer details come from `secureedge.bank.*` (`GRIEVANCE_OFFICER`, `GRIEVANCE_PHONE`,
`GRIEVANCE_EMAIL`) and are printed on every recovery message.

Reports: `secureedge.reporting.crilc-threshold` (₹5 crore - large-exposure threshold for CRILC data).
The CIC file uses the uniform consumer field order; map it to each CIC's exact layout (e.g. CIBIL TUDF) with the
bureau contracts.

IRACP: `cfg_asset_class_rule` (DPD bands, NPA-age bands in months) and `cfg_provision_rate` (secured /
unsecured %) hold the Blueprint values - replace with the bank's board-approved policy before go-live.

Sanction: `secureedge.sanction.validity-days` (30) and `secureedge.sanction.gst-percent` (18) on fees.
Policy rules, delegation of powers and product charges are database configuration (`cfg_policy_rule`,
`cfg_delegation_matrix`, `cfg_product_charge`) — the seeded values are development defaults and must be
replaced with the bank's credit policy and delegation before UAT.

Name-match bands: `secureedge.kyc.name-match.auto-pass` (90) and `.review` (70) — change only with
compliance sign-off. Verify Edge timeouts/retries: `secureedge.integration.verify-edge.*`.

Policy values (`secureedge.security.password.*`, token lifetimes) are in `application.yml` and can be
overridden per environment with standard Spring relaxed binding, e.g.
`SECUREEDGE_SECURITY_PASSWORD_MAX_FAILED_ATTEMPTS=3`.

**Key rotation:** `PII_ENCRYPTION_KEY` cannot simply be replaced — existing ciphertext must be
re-encrypted. A re-encryption job is a planned task (see BLUEPRINT_STATUS.md); until then treat the
key as permanent and store it in the bank's vault/HSM, separately from database backups.

**CI secrets / setup (task 43):** the `dependency-check` job (OWASP, fails on CVSS 7 or higher) is skipped until the repository
secret `NVD_API_KEY` is set: request a free key at https://nvd.nist.gov/developers/request-an-api-key, then add it under
Settings > Secrets and variables > Actions. The `secret-scan` job (gitleaks) needs no secret. To run it locally before pushing:
`gitleaks detect --source . --config .gitleaks.toml --redact`.

**Audit retention (task 44):** `AUDIT_RETENTION_YEARS` (default 10, minimum 8: confirm the period with the bank's compliance),
`AUDIT_ARCHIVE_AFTER_MONTHS` (24) and `AUDIT_ARCHIVE_DIR` (default `./data/audit-archive`: point it at backed-up storage in
UAT/prod). The archive job only copies; rows past the retention period are deleted by a DBA with `deploy/db/audit-purge.sql`
(run as `lending_owner`, `-v years=N`), and only rows already archived are removed.

**Circuit breaker (task 45):** `CIRCUIT_BREAKER_ENABLED` (default true). Thresholds are `secureedge.integration.circuit-breaker.*` in
`application.yml` (failure rate 50% of the last 20 calls, minimum 10 calls, 30 s open, 3 trial calls). When a breaker is open the
adapter answers "unavailable" at once: KYC checks go to manual review, e-mail is re-queued, uploads are rejected (virus scanner
fails closed). Watch `secureedge_circuit_breaker_state` in Prometheus. A new real adapter must call `ExternalCallGuard`.

**Load test servers (task 46):** start the server under load test with `MAX_CONCURRENT_SESSIONS=1000`, otherwise each sign-in of the
same user ends the previous session. The `prod` profile (`application-prod.yml`) turns off `/v3/api-docs` and Swagger UI.
