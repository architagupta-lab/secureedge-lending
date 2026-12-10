# Communication layer (Blueprint 16.4 – 16.7)

`platform.communication` runs the reminder and collection journey for every loan: which message goes out on which
channel and when, and every guardrail of Blueprint 16.5. It is data-driven — journeys, caps, templates and scripts are
rows, changed on **Administration → Communication** (permission `COMMUNICATION:CONFIG`) and audited.

## The journey (seeded `STANDARD`, Blueprint 16.4)

| When | Channel(s) | Notes |
|---|---|---|
| Disbursal day | SMS `LOAN_DISBURSED` (any time), WhatsApp `WELCOME_LOAN`, e-mail `WELCOME_LOAN` with the KFS copy attached | transactional - not capped, not paused |
| Due − 7 | WhatsApp `EMI_REMINDER` → SMS fallback when not opted in | text says "will be auto-debited" for NACH / UPI AutoPay loans, "is payable at branch or online" otherwise |
| Due − 3 | WhatsApp + e-mail `EMI_REMINDER_LINK` (UPI link); voice bot `EMI_REMINDER_CALL` if **high bounce-risk** | |
| Due − 1 | SMS `EMI_DUE_TOMORROW` + push, high bounce-risk only | |
| Due day | NACH presentation (EOD #3) | no customer message |
| Bounce | SMS `NACH_BOUNCED`, WhatsApp `BOUNCE_PAY_LINK` (UPI link, reply PROMISE / AGENT), voice bot `BOUNCE_CALL` (PTP capture) → tele-caller if the bot is unavailable | at NACH return ingestion |
| DPD 1 | SMS `EMI_MISSED` (once per overdue episode) | |
| DPD 2–30 | WhatsApp every 3 days, voice bot every 3 days, SMS `COLLECTION_REMINDER` weekly | |
| Broken PTP | tele-caller call-back task | from collections' PTP settlement |
| DPD 31–60 | human tele-calling (collections, TELE channel) + voice bot every 5 days + weekly SMS | |
| DPD 61–90 | field visit (collections, FIELD channel) + weekly SMS and WhatsApp | |
| DPD 90+ | legal / field (collections); SMS every 15 days; **no bot calls** (hard rule) | |
| Closure | SMS `LOAN_CLOSED`, WhatsApp + e-mail NOC (attached), SMS document-return reminder (+7 days), feedback e-mail (+2 days, unsubscribable) | |

"High bounce-risk" = any bounce in 180 days, a broken promise, or current arrears (rules); when
`NACH_BOUNCE_PREDICTION` is ASSIST / AUTO its model decides.

**Where triggers come from.** EOD #11 `ReminderJourneyJob` (lms.collection, after DPD and collection allocation) evaluates
due − N and DPD steps for every serviced loan and queues them for the next morning. Disbursal (CBS outbox handler), NACH
bounce (`NachService`), broken promise (collection EOD) and closure (`ClosureService`) call
`CommunicationApi.onEvent` in their own transaction; due messages are sent right after commit. A scheduler sends the
rest every 5 minutes (`secureedge.communication.dispatch-cron`); operations can also press **Send due messages**.

## Guardrails (Blueprint 16.5) and where they are enforced

| Rule | Enforcement |
|---|---|
| Calls (bot or human) and reminders only 08:00–19:00 IST | dispatch keeps the message queued outside its window; step validation refuses hours outside 08:00–19:00 (COM-101); collections refuses agent calls / visits (COL-101) |
| Call recording, retention ≥ 6 months | provider recording / transcript keys on `com_call`; `retain_until` = call date + `recording-retention-days` (180 - **confirm with compliance**); EOD housekeeping deletes the recording at the provider and clears the key |
| Grievance officer on every recovery communication | recovery SMS / WhatsApp templates must contain `{grievance}` (COM-104); recovery e-mails get a footer; recovery scripts must contain `{grievance}` |
| AI voice says it is automated, on behalf of the bank | scripts must start with `{disclosure}` (COM-105); provider callback `disclosureSpoken=false` raises a conduct flag |
| No threats, false statements, no contacting relatives | `RecoveryConduct` refuses such scripts (COM-105) and flags call transcripts (`compliance_flags`, security audit, ops alert); `CALL_MONITORING` adds model flags when switched on |
| Scripts / prompts versioned and approved | `com_script` versions, maker-checker (COM-107), previous version retired; AI prompt versions in `ai_inference_log` |
| Frequency caps per customer per day / week | `com_frequency_cap` (SMS 2/6, WhatsApp 2/6, e-mail 2/5, push 2/6, voice bot 1/3); transactional messages not counted |
| SMS only via DLT templates | `sms_en.properties` (`CODE.text` + `CODE.dlt`); a step cannot use an SMS code without a DLT id (COM-103) |
| WhatsApp only with opt-in and Meta-approved templates outside the 24 h session | `com_preference.whatsapp_opt_in` + source (COM-108); templates need `provider_template_id`; free text only in the session the customer opened |
| E-mail unsubscribe for non-mandatory mail | signed link in every non-mandatory e-mail → `GET /api/v1/public/communication/unsubscribe` |
| "Talk to a human" / "stop calls" at any time | WhatsApp keywords (AGENT, STOP CALLS, STOP, DISPUTE, COMPLAINT) and bot-call outcomes; human request pauses bot contact for 7 days and opens a call-back task |
| Disputes / complaints pause automated collection | `com_pause` (DISPUTE, COMPLAINT, HUMAN_REQUESTED, OTHER) - reminder and recovery messages and bot calls are suppressed; transactional alerts continue; collections gets a DISPUTE_REVIEW task |
| DPDP consent, PII masking | voice bot / WhatsApp bot / reminder orchestration only with `com_preference.ai_consent`; stored content is PII-masked, mobile / e-mail never stored in clear (hash for reply matching) |
| No bot calls beyond 90 DPD | engine skips, dispatcher suppresses (`NO_BOT_CALLS_90_PLUS`), step validation refuses (COM-102) |

Every message keeps its outcome: `SENT / DELIVERED / READ / REPLIED`, `SUPPRESSED` with the reason (e.g. `NO_OPT_IN`,
`FREQUENCY_CAP`, `PAUSED_DISPUTE`, `STOP_CALLS`, `AI_OFF`, `CHANNEL_NOT_CONFIGURED`), `EXPIRED` (not sent in time) or
`FAILED` (provider error after 3 attempts). When a channel cannot reach the customer the step's **fallback** is used
(e.g. WhatsApp → SMS, voice bot → tele-caller).

## AI switches used here (all OFF by default)

| Feature | Effect when ASSIST / AUTO | Off / no consent |
|---|---|---|
| `VOICE_AGENT` | AUTO: the provider's bot calls with the approved script; ASSIST: a tele-caller task with the script | step fallback (or suppressed `AI_OFF`) |
| `WHATSAPP_BOT` | model reads the reply's intent | keyword rules; injection attempts always go to a person |
| `EMI_REMINDER_ORCHESTRATION` | sends at the hour the customer usually reads, inside the step window | step's start hour |
| `NACH_BOUNCE_PREDICTION` | decides "high bounce-risk" | rules above |
| `CALL_MONITORING` | adds model conduct flags to call outcomes | rule-based flags only |

The built-in `RULES / rules-1` provider implements all five deterministically; a vendor model is a new `AiProvider`
bean plus an approved model-registry row (docs/AI.md).

## Providers to wire per bank

| Port | Dev | Production default | Webhook (public, HMAC `X-Signature`) |
|---|---|---|---|
| `SmsPort` | mock | bank's DLT aggregator adapter | — |
| `EmailPort` (with attachments) | mock | SMTP relay adapter | — |
| `WhatsAppPort` | mock | `none` until the BSP adapter exists | `POST /api/v1/integrations/whatsapp/webhook` - `{"type":"message","messageId","from","text"}` or `{"type":"status","messageId","status":"DELIVERED|READ|FAILED"}` |
| `VoicePort` | mock | `none` | `POST /api/v1/integrations/voice/callback` - `{"callId","status","outcome","durationSec","ptpDate","ptpAmount","recordingKey","transcriptKey","transcript","sentiment","disclosureSpoken"}`; outcomes PTP, HUMAN_REQUESTED, STOP_CALLS, DISPUTE, COMPLAINT, WRONG_NUMBER, ANSWERED, NO_ANSWER |
| `PushPort` | mock | `none` | — |
| `PaymentLinkPort` | mock (`upi://pay`) | `none` (messages say "pay at your branch") | `POST /api/v1/integrations/payment-link/callback` - `{"linkId","status":"SUCCESS","amount","utr"}` → receipt mode UPI (idempotent) |

With a channel set to `none`, journeys record `CHANNEL_NOT_CONFIGURED` and use the step's fallback - nothing breaks.

## Operations

* **Loan → Communication tab** (`COMMUNICATION:VIEW`): every message with its status / reason, calls (recording kept
  until, conduct flags, promises), bot conversations, payment links, preferences, pauses.
* `COMMUNICATION:MANAGE` (operations, collection manager, branch officer): record WhatsApp opt-in (with its source),
  stop / allow automated calls, AI consent, language, pause and resolve.
* Call-back and dispute tasks appear in **My tasks** for the collection manager (overdue loans) or operations.

## Open items (bank / compliance to confirm)

* recording retention period (default 180 days) and transcript storage location of the chosen voice provider;
* DLT ids and Meta template ids for the seeded templates (placeholders in dev), Hindi / regional template texts;
* frequency caps and journey cadence (seed values are a reasonable default, not a regulatory figure).
