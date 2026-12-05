# AI layer (Blueprint 16)

AI is an optional, switchable assist layer. **Every feature is OFF until two administrators switch it on**, every
feature has a non-AI fallback, and a human always makes credit, rejection, NPA, waiver and restructuring decisions.

## How a call works (`platform.ai`, Blueprint 16.6)

Business code calls only `AiGateway.run(feature, context, input, OutputType)` and gets an `AiResult`. `isApplied()` is
true only in ASSIST / AUTO with confidence at or above the threshold; otherwise the caller takes its fallback.

| Step | What happens | Result status if it stops here |
|---|---|---|
| 1 | Global kill switch on? | `KILLED` |
| 2 | Feature suspended automatically (error rate / cost)? | `OFF` |
| 3 | Resolve the switch: CHANNEL > closest BRANCH / region > PRODUCT > GLOBAL; no row = OFF | `OFF` |
| 4 | Outside the feature's allowed hours (IST)? | `OUTSIDE_HOURS` |
| 5 | Customer-facing feature without DPDP consent? | `NO_CONSENT` |
| 6 | Daily cost limit reached? (also suspends the feature, ops alerted) | `COST_LIMIT` |
| 7 | Provider / model not APPROVED in `ai_model_registry`? | `ERROR` |
| 8 | Aadhaar numbers removed from the input - always, any provider | |
| 9 | Customer-supplied text: prompt-injection check | `BLOCKED_INPUT` |
| 10 | External provider: PII masked (PAN, mobile, account, e-mail, Aadhaar) | |
| 11 | Provider called; failure is caught (and counted toward automatic OFF) | `ERROR` |
| 12 | SHADOW: logged, value hidden from users | `SHADOW` |
| 13 | Confidence below threshold | `LOW_CONFIDENCE` |
| 14 | Applied | `APPLIED` |

Every call from step 7 on is written to `ai_inference_log` (masked input + hash, output, confidence, reasons,
latency, cost, model version, prompt version, applied) in its own transaction, so it survives a business rollback.

## Switches and governance

- Change a switch: *Administration → AI settings → Change* (or `POST /api/v1/admin/ai/features/{code}/changes`). It takes
  effect when **another** administrator approves (`AI-103` for the requester). Every change is audited (`AI_CONFIG`).
- A model can be switched on only if it is `APPROVED` in `ai_model_registry` (`AI-102`) - record the validation report
  and approver there first.
- Kill switch: one action turns all AI off instantly; reason mandatory; audited; operations alerted by SMS / e-mail.
- Automatic OFF: ≥ 50% errors over the last 20 calls (`secureedge.ai.max-error-rate`, `error-window`) or the daily cost
  limit. Operations are alerted; the next approved change for the feature re-enables it.
- Rollout rule (16.8): new features start in SHADOW; move to ASSIST only after the accuracy target is met
  (e.g. OCR ≥ 98% field accuracy); monitoring shows calls, applied, errors, latency, cost and human acceptance.
- Human feedback: the *AI checks* panel on the application lets users mark each result correct / partly right / wrong
  (reason required for the last two) - stored in `ai_feedback`, shown as accepted / feedback in monitoring.

## Features available now

| # | Feature | Provider | Behaviour |
|---|---|---|---|
| 16.2 #15 | `SANCTION_CONSISTENCY` | `RULES / rules-1` (on-premise, deterministic, no data leaves the bank) | Before eSign: sanction terms vs KFS record (sanction id, net disbursal, total payable = principal + interest + charges) vs every number printed in the sanction letter, KFS and agreement (amount, ROI, tenure, EMI, fee, GST, APR, net disbursal, total payable) - 26 checks. **AUTO** blocks eSign with readable reasons (`DOCN-113`, audited even though the request rolls back); ASSIST / SHADOW record only; **OFF / kill switch = unchanged manual checklist**. |

| 16.3 | `NACH_BOUNCE_PREDICTION` | `RULES / rules-1` | Score from bounces in 180 days, broken promises, arrears, no auto-debit; `highRisk` (score ≥ 40) decides the journey's HIGH_RISK steps (voice bot at due − 3, SMS / push at due − 1). Default SHADOW recommendation; OFF = same rule in code. |
| 16.3 | `EMI_REMINDER_ORCHESTRATION` | `RULES / rules-1` | Send hour = the hour the customer most often read / replied, inside the step window (needs AI consent). OFF = start of the step window. |
| 16.3 | `WHATSAPP_BOT` | `RULES / rules-1` | Intent of a WhatsApp reply (AGENT, STOP CALLS, STOP, DISPUTE, COMPLAINT, PROMISE date amount, PAY, HELP) in English / Hindi keywords; prompt-injection attempts are routed to a person. OFF = the same keyword rules in code. |
| 16.3 | `VOICE_AGENT` | voice provider (`VoicePort`) | AUTO: the provider's bot calls with the approved script (disclosure first, opt-out, grievance); ASSIST: tele-caller task with the script; SHADOW / OFF / no consent: the step's fallback. Never beyond 90 DPD. |
| 16.3 | `CALL_MONITORING` | `RULES / rules-1` | Recovery-conduct flags on call transcripts (threats, third-party contact, abuse, missing disclosure). The rule check also runs with the feature OFF. |

The communication journeys that use these are described in [COMMUNICATION.md](COMMUNICATION.md).

All other Blueprint 16.2 / 16.3 features are registered in `AiFeature` (OFF) and need a provider: an OCR / LLM / face /
speech vendor or the bank's ML model-serving service, each added as an `AiProvider` bean and registered in
`ai_model_registry`. Prefer on-premise / India-hosted models for KYC and financial data; external providers only ever
receive masked input.

## Provider contract

```java
public interface AiProvider {
    String code();                 // matches cfg_ai_feature.provider and ai_model_registry.model_code
    boolean external();            // true = input is PII-masked before the call
    boolean supports(AiFeature f);
    Output invoke(AiFeature f, String promptVersion, JsonNode input);  // value, confidence 0-1, reasons, cost, modelVersion
}
```

Prompts must be approved by compliance and versioned (`prompt_version` on the switch, stored with every inference).
