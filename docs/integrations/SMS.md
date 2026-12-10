# SMS (msg24x7, TRAI DLT)

Port: `platform.integration.api.SmsPort` · Adapters: `Msg24x7SmsAdapter` (real), `MockSmsAdapter` (default)
· Selected by `SMS_MODE` (`mock` | `http`). API: https://control.msg24x7.com/swagger/index.html

## What is sent

| When | SMS (template code) | Source |
|---|---|---|
| Officer sends the KFS acceptance OTP | `KFS_ACCEPT_OTP` | `DocumentationService.sendOtp` (direct, any time) |
| Loan disbursed | `LOAN_DISBURSED` | communication journey |
| 7 / 3 days before an EMI, customer not on WhatsApp | `EMI_REMINDER` | communication journey (WhatsApp fallback) |
| 1 day before an EMI (high-risk loans) | `EMI_DUE_TOMORROW` | communication journey |
| NACH / mandate bounce | `NACH_BOUNCED` | communication journey |
| 1 day past due | `EMI_MISSED` | communication journey |
| 2+ days past due (every 7 / 15 days) | `COLLECTION_REMINDER` | communication journey |
| Loan closed | `LOAN_CLOSED` | communication journey |
| 7 days after closure | `DOCUMENT_RETURN` | communication journey |
| EOD failure, AI switch off, call-conduct flag | `OPS_ALERT` to `OPS_ALERT_MOBILES` | `NotificationService.alertOps` |

Texts and DLT template ids: `src/main/resources/templates/notifications/sms_en.properties`
(`CODE.text`, `CODE.dlt`). `SANCTION_ISSUED` is defined but not sent anywhere.

## Settings

| Setting | Env | Value |
|---|---|---|
| `secureedge.integration.sms.mode` | `SMS_MODE` | `mock` (default) / `http` |
| `secureedge.integration.sms.base-url` | `SMS_BASE_URL` | `https://control.msg24x7.com` |
| `secureedge.integration.sms.client-id` | `SMS_CLIENT_ID` | msg24x7 → Developer API → Client Id |
| `secureedge.integration.sms.api-key` | `SMS_API_KEY` | msg24x7 → Developer API → API Key |
| `secureedge.integration.sms.sender-id` | `SMS_SENDER_ID` | `SECFTD` (DLT header) |
| `secureedge.integration.sms.entity-id` | `SMS_ENTITY_ID` | DLT Principal Entity Id (msg24x7 → My Profile → Entity Id) |
| `secureedge.alerts.sms-mobiles` | `OPS_ALERT_MOBILES` | empty = ops alerts by e-mail only |

On a developer laptop put them in `config/application-local.yml` (git-ignored). Never commit the key.
Keep `mode: mock` locally unless you are testing: every real SMS is billed.

## Call

`POST /api/v2/SendSMS`, JSON:

```json
{
  "apiKey": "…", "clientId": "…", "senderId": "SECFTD",
  "mobileNumbers": "919876543210",
  "message": "<rendered text, identical to the DLT template>",
  "templateId": "<DLT template id>", "principleEntityId": "<PE id>",
  "is_Unicode": false, "is_Flash": false, "isRegisteredForDelivery": true, "dataCoding": 0,
  "coRelator": "<our reference, e.g. APP-2026-0001/KFS>"
}
```

Answer `{"errorCode": 0, "errorDescription": "Success", "data": …}`. `errorCode` 0 = accepted; the message id
from `data` is stored as the notification's provider reference. Any other code, a per-number
`messageErrorCode`, an HTTP error or a timeout throws.

Other msg24x7 APIs (not used by the app yet): `GET /api/v2/MessageStatus?MessageId=` (delivery),
`GET /api/v2/Balance` (credits), `GET /api/v2/Template` (templates with their DLT ids).

## Behaviour

* Mobile numbers are sent as `91` + 10 digits (`+91 98765 43210`, `09876543210` are normalised).
* Non-English text (Hindi) is sent as Unicode automatically.
* **Template id not registered yet:** while `CODE.dlt` is still a placeholder (`DLT-…`, not the numeric DLT id)
  nothing is sent: the call is logged as `SKIPPED` and fails, so the journey message is retried and then
  marked FAILED, and the KFS OTP screen shows an error. Locally (`mock`) everything works as before.
* One attempt per call, no automatic retry (an OTP must not go out twice); the dispatcher / SMS queue retry.
* Every call is logged in `int_api_log` with `system = 'SMS'`, masked mobile, template id and length only,
  never the text (it may contain an OTP).

## Registering the templates on DLT

1. Register each template below on the DLT portal (content type **Service Implicit**, header **SECFTD**).
   Each `{#var#}` holds at most 30 characters. Copy the text exactly, including punctuation and spaces.
2. Add the approved template in msg24x7 (Manage Template) with its DLT template id, if the panel asks for it.
3. Put the DLT template id in `sms_en.properties` (`CODE.dlt=1707…`), commit, deploy.

| Code | DLT template text |
|---|---|
| `KFS_ACCEPT_OTP` | `Your OTP to accept the Key Fact Statement for loan {#var#} of Rs {#var#} is {#var#}. Valid 10 minutes. Do not share. - SecureEdge Bank` |
| `LOAN_DISBURSED` | `Your loan {#var#} is disbursed. Rs {#var#} credited to your account ending {#var#}. - SecureEdge Bank` |
| `EMI_REMINDER` | `Reminder: EMI of Rs {#var#} for loan {#var#} is due on {#var#} and {#var#}. Please keep funds ready. - SecureEdge Bank` |
| `EMI_DUE_TOMORROW` | `Your EMI of Rs {#var#} for loan {#var#} is due tomorrow ({#var#}). Please keep funds in your account. - SecureEdge Bank` |
| `NACH_BOUNCED` | `Your EMI of Rs {#var#} for loan {#var#} could not be collected (mandate returned). Please pay to avoid charges. Grievance: {#var#}, {#var#}, {#var#} - SecureEdge Bank` |
| `EMI_MISSED` | `Your EMI for loan {#var#} was not received. Rs {#var#} is now overdue. Please pay today to avoid charges. Grievance: {#var#}, {#var#}, {#var#} - SecureEdge Bank` |
| `COLLECTION_REMINDER` | `Your loan {#var#} has an overdue amount of Rs {#var#}. Please pay at the earliest to avoid charges. For help call your branch. Grievance: {#var#}, {#var#}, {#var#} - SecureEdge Bank` |
| `LOAN_CLOSED` | `Your loan {#var#} is closed. Your NOC is ready and original documents will be returned within 30 days. - SecureEdge Bank` |
| `DOCUMENT_RETURN` | `Loan {#var#}: your original documents are ready for collection at your branch and will be returned by {#var#}. - SecureEdge Bank` |

Notes:

* The grievance line is "officer, phone, e-mail" (`GRIEVANCE_OFFICER`, `GRIEVANCE_PHONE`, `GRIEVANCE_EMAIL`),
  registered as three variables; keep each of the three within 30 characters.
* `EMI_REMINDER`'s last variable is "will be auto-debited" or "is payable at branch or online".
* If the DLT entity is not registered as "SecureEdge Bank", change the sign-off in both `sms_en.properties`
  and the DLT text before registering: they must be identical.
* Not registered: `SANCTION_ISSUED` (not sent) and `OPS_ALERT` (free text, DLT would reject it; ops alerts
  go by e-mail, leave `OPS_ALERT_MOBILES` empty).
* Texts over 160 characters are billed as 2 SMS (the three recovery templates with the grievance line).
