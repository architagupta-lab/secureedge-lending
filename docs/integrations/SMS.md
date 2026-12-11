# SMS (msg24x7, TRAI DLT)

Port: `platform.integration.api.SmsPort` · Adapters: `Msg24x7SmsAdapter` (real), `MockSmsAdapter` (default)
· Selected by `SMS_MODE` (`mock` | `http`). API: https://control.msg24x7.com/swagger/index.html

## What is sent

| When | SMS (template code) | Source |
|---|---|---|
| Officer sends the KFS acceptance OTP | `KFS_ACCEPT_OTP` | `DocumentationService.sendOtp` (direct, any time) |
| Application sanctioned / re-sanctioned | `SANCTION_ISSUED` (+ e-mail with sanction letter and KFS) | `CustomerDecisionNotifier` |
| Application rejected (any stage) | `APPLICATION_REJECTED` (+ rejection letter PDF, e-mailed) | `CustomerDecisionNotifier` |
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
(`CODE.text`, `CODE.dlt`); Hindi texts in `sms_hi.properties` (own DLT ids).

## Settings

| Setting | Env | Value |
|---|---|---|
| `secureedge.integration.sms.mode` | `SMS_MODE` | `mock` (default) / `http` |
| `secureedge.integration.sms.base-url` | `SMS_BASE_URL` | `https://control.msg24x7.com` |
| `secureedge.integration.sms.client-id` | `SMS_CLIENT_ID` | msg24x7 → Developer API → Client Id |
| `secureedge.integration.sms.api-key` | `SMS_API_KEY` | msg24x7 → Developer API → API Key |
| `secureedge.integration.sms.sender-id` | `SMS_SENDER_ID` | `SECFTD` (DLT header) |
| `secureedge.integration.sms.entity-id` | `SMS_ENTITY_ID` | DLT Principal Entity Id (msg24x7 → My Profile → Entity Id) |
| `secureedge.integration.sms.low-balance-alert` | `SMS_LOW_BALANCE_ALERT` | `1000` credits |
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

## Delivery reports and credits (`SmsDeliveryTracker`)

* **Delivery:** every 30 minutes (`delivery-cron`) SMS sent 2 minutes to 48 hours ago without a final state are
  checked with `GET /api/v2/MessageStatus?MessageId=`. The gateway's word (DELIVRD, Delivered, UNDELIV, Failed,
  Submitted, ...) becomes `DELIVERED`, `FAILED` or `PENDING` in `ntf_notification.delivery_status`
  (`delivery_detail` keeps the gateway's own text, `delivered_at`, `delivery_checked_at`). Journey messages
  (`com_message`) move SENT → DELIVERED / FAILED through the `SmsDeliveryUpdated` event. After 48 hours
  without a final report the row is closed as `UNKNOWN`.
* **Credits:** every hour (`balance-cron`) `GET /api/v2/Balance`; below `low-balance-alert` (env
  `SMS_LOW_BALANCE_ALERT`, default 1000 credits) an ops alert e-mail goes to `OPS_ALERT_EMAILS`, once a day.
* These two GET calls carry the key in the query string (the gateway offers nothing else); the URL is never logged.
* In `mock` mode nothing is polled.
* The exact status words of msg24x7 are confirmed on the first live test: check `int_api_log`
  (`system = 'SMS'`, `endpoint = 'status'`) and `ntf_notification.delivery_detail`.

```sql
select template_code, delivery_status, count(*) from ntf_notification
where channel = 'SMS' and sent_at > now() - interval '1 day' group by 1, 2 order by 1, 2;
```

Not used by the app: `GET /api/v2/Template` (templates with their DLT ids).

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
| `SANCTION_ISSUED` | `Your loan {#var#} is sanctioned for Rs {#var#} at {#var#}% for {#var#} months. Review the KFS with your branch. - SecureEdge Bank` |
| `APPLICATION_REJECTED` | `Your loan application {#var#} could not be approved. The reason is in the letter sent to you; you may also ask your branch. - SecureEdge Bank` |

Notes:

* The grievance line is "officer, phone, e-mail" (`GRIEVANCE_OFFICER`, `GRIEVANCE_PHONE`, `GRIEVANCE_EMAIL`),
  registered as three variables; keep each of the three within 30 characters.
* `EMI_REMINDER`'s last variable is "will be auto-debited" or "is payable at branch or online".
* If the DLT entity is not registered as "SecureEdge Bank", change the sign-off in both `sms_en.properties`
  and the DLT text before registering: they must be identical.
* Not registered: `OPS_ALERT` (free text, DLT would reject it; ops alerts go by e-mail, leave `OPS_ALERT_MOBILES` empty).
* Hindi templates (`sms_hi.properties`) are registered separately, with their own DLT ids.
* Texts over 160 characters are billed as 2 SMS (the three recovery templates with the grievance line).
