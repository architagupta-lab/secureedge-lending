# Deployment runbook

Single-server deployment with Docker Compose: **PostgreSQL 16 · API · ClamAV · web · nginx (TLS) · certbot**.
Suitable for UAT and for a first production go-live. For the bank's DC/DR topology (2+ app nodes,
DB primary/standby — Blueprint 14.4) see §11.

> Validation status: the nginx config, DB init/grants, Flyway roles, scripts (shellcheck) and the whole
> UI→proxy→API path were tested outside Docker. **Run the first deployment on a UAT server** and use
> `scripts/verify.sh` before pointing users at it.

## 1. Server requirements

| | Minimum (UAT / pilot) | Recommended (production) |
|---|---|---|
| OS | Ubuntu 22.04 / 24.04 LTS | same |
| CPU / RAM | 2 vCPU / 6 GB (ClamAV needs ~1.5–2 GB) | 4 vCPU / 16 GB |
| Disk | 40 GB SSD | 200 GB SSD + separate backup storage |
| Network | ports 22, 80, 443 inbound; outbound HTTPS | same; India region / bank DC (data localisation) |

A DNS **A record** for your domain (e.g. `lending.yourbank.in`) must point to the server before §4.

## 2. Prepare the server (once, as root)

```bash
git clone <backend-repo-url> /opt/secureedge-lending/secureedge-lending
git clone <web-repo-url>     /opt/secureedge-lending/secureedge-lending-web
sudo /opt/secureedge-lending/secureedge-lending/deploy/scripts/server-setup.sh deploy
```
Installs Docker, enables the firewall (22/80/443 only), fail2ban, automatic security updates,
sets UTC, adds swap on small servers, creates the `deploy` user. Log in as `deploy` from now on.

## 3. Create secrets

```bash
cd /opt/secureedge-lending/secureedge-lending/deploy
./scripts/generate-secrets.sh lending.yourbank.in it-ops@yourbank.in
```
Creates `deploy/.env` (mode 600) with random DB passwords, PII keys and JWT secret.
Review it (`SPRING_PROFILES_ACTIVE=uat` for UAT). **Immediately store `PII_ENCRYPTION_KEY` and
`PII_HASH_KEY` in the bank's vault**: without them encrypted PAN/mobile data in any backup is unreadable.
`WEB_SRC` must point at the web checkout (default `../../secureedge-lending-web` matches §2).

## 4. TLS certificate

**Option A — Let's Encrypt (internet-facing):**
```bash
./scripts/init-ssl.sh --staging   # optional dry run against the staging CA
./scripts/init-ssl.sh
```
Renewal is automatic (certbot checks every 12 h; nginx reloads every 6 h).

**Option B — certificate from the bank's CA (intranet / required by IS policy):**
```bash
docker compose -f docker-compose.prod.yml --env-file .env run --rm --entrypoint sh certbot -c \
  "mkdir -p /etc/letsencrypt/live/$DOMAIN"
docker compose -f docker-compose.prod.yml --env-file .env cp fullchain.pem certbot:/etc/letsencrypt/live/$DOMAIN/fullchain.pem
docker compose -f docker-compose.prod.yml --env-file .env cp privkey.pem   certbot:/etc/letsencrypt/live/$DOMAIN/privkey.pem
```
`fullchain.pem` = server certificate followed by intermediates. Remove the `certbot` service from
`docker-compose.prod.yml` so it does not try to renew, and diarise the expiry date.

## 5. Deploy

```bash
./scripts/deploy.sh 0.1.0
```
Builds both images (tagged `0.1.0`), backs up the DB if it exists, starts db → api → web → proxy,
waiting for each health check, then runs `scripts/verify.sh`:

```
  ok   API healthy (inside container)
  ok   HTTPS serves the web app
  ok   HTTP redirects to HTTPS
  ok   HSTS header present
  ok   API reachable, auth enforced
  ok   Public EMI endpoint works
  ok   Actuator not public
  ok   Certificate valid > 7 days
```
Flyway migrations run automatically at API start as `lending_owner`; the API itself runs as `lending_app`.

## 6. First administrator and master data (fresh install)

```bash
./scripts/create-admin.sh it.admin "IT Administrator" HO001 "Head Office, Patna"
```
Prints a temporary password. Sign in at `https://<domain>`; you are forced to set a new password.
Then, as that admin, set up masters through the API (Swagger in UAT: `https://<domain>/swagger-ui.html`):

| Order | Endpoint | Notes |
|---|---|---|
| 1 | `POST /api/v1/admin/branches` | regional offices (`type: RO`, `parentCode: HO001`), then branches (`type: BRANCH`, `parentCode: <RO>`) |
| 2 | `POST /api/v1/admin/products` | each loan product version (limits, card rate, rounding) |
| 3 | `POST /api/v1/admin/users` | staff with roles and branch; they change password at first login |

Reason codes, loan purposes, roles and permissions are created by migrations. For hundreds of branches,
load them with SQL in one transaction (same columns as `mst_branch`) and record it in the change ticket.

## 7. Updating to a new version

```bash
cd /opt/secureedge-lending/secureedge-lending && git pull
cd ../secureedge-lending-web && git pull
cd ../secureedge-lending/deploy && ./scripts/deploy.sh 0.2.0
```
Rules for releases: migrations must be backward compatible (add columns first, drop in a later
release), so the previous image still runs against the new schema.

## 8. Rollback

```bash
./scripts/rollback.sh 0.1.0      # re-runs the previous image tag; database untouched
```
If a migration itself must be undone, restore the automatic pre-deploy backup (§9).

## 9. Backups and restore

```bash
./scripts/backup-db.sh                       # manual
crontab -e   # daily 01:30:
30 1 * * * /opt/secureedge-lending/secureedge-lending/deploy/scripts/backup-db.sh >> /var/log/lending-backup.log 2>&1
./scripts/restore-db.sh /var/backups/secureedge-lending/lending-<timestamp>-daily.dump
```
Backups are `pg_dump -Fc` with SHA-256 checksum, 14-day retention, optional GPG encryption
(`BACKUP_GPG_RECIPIENT`). **Copy them off the server** (bank backup system / object storage) and
**test a restore monthly** on a UAT server. RBI/bank retention for financial and audit data is 8–10
years (Blueprint 12.2) — keep long-term copies in the bank's archive, not on this server.
With `DOCUMENT_STORAGE_MODE=s3` the documents are in the bucket, not the documents volume: their backup is bucket
versioning (docs/integrations/S3_STORAGE.md); restore database and bucket to the same point in time.

### Antivirus (ClamAV)

The `clamav` container downloads signatures at start and every few hours (needs outbound HTTPS to
`database.clamav.net`; it is on a separate outbound-only `updates` network, the database is not).
First start takes a few minutes; until then uploads return **DOC-104** (fail closed) — expected.
Intranet without internet: run a private ClamAV mirror and set `PrivateMirror` in a mounted
`freshclam.conf`, or copy `.cvd` files into the `clamav-db` volume on a schedule.
Check: `docker compose ... exec clamav clamdscan --version` shows the signature date.

### Credit bureau

Production starts with `BUREAU_MODE=none`: every bureau pull returns "not configured", so applications
stop at credit assessment. This is deliberate — the mock bureau must never feed a real credit decision.
Once the bank chooses its bureau (Blueprint 15.3), a real adapter is added behind `CreditBureauPort`
and the mode switched. UAT can run with `BUREAU_MODE=mock` (predictable test data, see
`MockCreditBureauAdapter`).

### End of day

EOD runs for the current business date and then rolls it (skipping `mst_holiday`). Trigger it once per
day from the bank's scheduler (or cron on the server) with an OPERATIONS/ADMIN service account:
`POST /api/v1/admin/eod/run`. It is safe to re-run after a failure (completed jobs are skipped; each job is
idempotent per date) and only one node can run it at a time. Check `GET /api/v1/admin/eod` or the
"End of day" screen; failed items are in `bat_job_error`.

### First EOD after upgrading to 0.9

Provisioning runs at month-end. If the last month-end ran under an older version (or was a holiday), the
first EOD after the upgrade provisions as of that month-end automatically (catch-up). Check
`select as_of_date, count(*), sum(provision) from lms_provision group by 1 order by 1;`.

### EOD failures

Set `OPS_ALERT_MOBILES` / `OPS_ALERT_EMAILS` before go-live. Follow `docs/runbooks/eod-failure.md`.

### Ledger and GL integrity

`lms_ledger_entry` and `acc_gl_entry` are append-only for the application role (like the audit tables).
Daily check: `select txn_ref from acc_gl_entry group by txn_ref having sum(case when dr_cr='DR' then amount
else 0 end) <> sum(case when dr_cr='CR' then amount else 0 end);` must return no rows.
Outbox health: `select status, count(*) from int_outbox group by 1;` - FAILED rows need attention.
NACH: presentations still `PRESENTED` a few days after the presentation date mean the sponsor bank's response
was not ingested - check the response feed or use the "NACH responses" screen. GL rows reach CBS through
the EOD GlPostingJob; the app role may update only `posted_to_cbs` / `cbs_ref` on `acc_gl_entry`.

### Documents

Encrypted files live in the `documents` volume. `backup-db.sh` writes `<dump>-documents.tar.gz` next
to every database dump and `restore-db.sh` restores both. A database without its document files (or
without `PII_ENCRYPTION_KEY`) is an incomplete restore.

## 10. Operations

| Task | Command (from `deploy/`) |
|---|---|
| Status | `docker compose -f docker-compose.prod.yml --env-file .env ps` |
| API logs | `docker compose -f docker-compose.prod.yml --env-file .env logs -f --tail 200 api` |
| Find a request by trace id | `... logs api \| grep <traceId>` (users see the trace id on error messages) |
| Restart API | `... restart api` |
| psql (read-only checks) | `... exec db psql -U postgres -d lending` |
| Unlock a user | `PUT /api/v1/admin/users/{id}` with `"unlock": true` (admin) |
| Metrics | Prometheus scrapes `api:9091/actuator/prometheus` (management port, internal network only) once the monitoring add-on is up; see docs/MONITORING.md. Without it the endpoint needs a token with `SYSTEM:MONITOR` |

### Troubleshooting

| Symptom | Likely cause / fix |
|---|---|
| `api` unhealthy after deploy | `logs api`: DB credentials (`.env`), missing key (`PII_*`, `JWT_SECRET`), failed migration |
| `Flyway ... no PostgreSQL user name specified` | `SPRING_FLYWAY_USER` set to empty — remove it or give a value |
| Browser login returns 403 | Origin/Host mismatch: keep `proxy_set_header Host $http_host` in nginx; set `CORS_ALLOWED_ORIGINS` if UI is on another domain |
| Uploads fail with DOC-104 | ClamAV not ready / down: `logs clamav`; signatures still downloading after first start |
| Upload fails with 413 | file > 10 MB (limit is intentional; nginx 12m covers multipart overhead) |
| 429 "Too many requests" on login | nginx limit 10/min per IP; wait, or raise `zone=login` rate for NAT'd branches sharing one IP |
| 503 "temporarily unavailable" | API down/restarting — check `ps` and `logs api` |
| certbot fails | DNS not pointing here, port 80 blocked, or rate limit — try `--staging` |
| "Session expired" loops | `JWT_SECRET` changed between instances, or server clock skew (`timedatectl`) |

## 11. Production hardening checklist (before go-live)

- [ ] VAPT done and findings closed (Blueprint 12.1)
- [ ] `SPRING_PROFILES_ACTIVE=prod`; no seed users exist (`select count(*) from sec_user` = your staff only)
- [ ] PII keys in vault; backup restore tested; off-server backup copy configured
- [ ] Monitoring/alerting on: API health, error rate, disk, backup job, certificate expiry
- [ ] Bank DC/DR: for 2+ app nodes run the `api` image behind the bank load balancer (stateless,
      JWT), use a managed/clustered PostgreSQL with streaming replica, keep `JWT_SECRET` and PII keys
      identical on all nodes
- [ ] Compliance review of RBI-related configuration (Blueprint 12.3)

## Communication providers and webhooks (v0.19)

* Production defaults `WHATSAPP_MODE`, `VOICE_MODE`, `PUSH_MODE`, `PAYMENT_LINK_MODE` to `none` - SMS and e-mail carry
  the journey until the bank's BSP / voice / payment-aggregator adapters are added (docs/COMMUNICATION.md).
* Expose only these public endpoints through nginx to the providers' IP ranges, each HMAC-verified with its own secret
  (`*_CALLBACK_SECRET`, at least 32 random bytes, from the vault): `POST /api/v1/integrations/whatsapp/webhook`,
  `POST /api/v1/integrations/voice/callback`, `POST /api/v1/integrations/payment-link/callback`; plus
  `GET /api/v1/public/communication/unsubscribe` (signed per customer) for e-mail links. Set `PUBLIC_BASE_URL`.
* Migration `V202612171000__platform_communication.sql` seeds the STANDARD journey, templates (placeholder DLT / Meta ids)
  and three approved voice scripts; replace template ids with the bank's registered ones before go-live.

