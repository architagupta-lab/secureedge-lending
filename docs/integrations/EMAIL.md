# E-mail (SMTP)

Port: `platform.integration.api.EmailPort` · Adapters: `SmtpEmailAdapter` (real), `MockEmailAdapter` (default)
· Selected by `EMAIL_MODE` (`mock` | `smtp`).

## What is sent

| When | E-mail | Source |
|---|---|---|
| Loan disbursed | Welcome mail (`WELCOME_LOAN`) | communication journey |
| 3 days before an EMI | EMI reminder with payment link (`EMI_REMINDER_LINK`), 09:00-19:00 | communication journey |
| Loan closed | Closure + NOC PDF attached (`LOAN_CLOSED_NOC`) | communication journey |
| 2 days after closure | Feedback (`FEEDBACK`), with unsubscribe link | communication journey |
| EOD failure, AI switch off, kill switch, call-conduct flag | Ops alert to `OPS_ALERT_EMAILS` | `NotificationService.alertOps` |

Caps (2/day, 5/week), quiet hours, opt-out and unsubscribe are applied before the adapter is called.

## Settings

| Setting | Env | Example |
|---|---|---|
| `secureedge.integration.email.mode` | `EMAIL_MODE` | `smtp` |
| `spring.mail.host` / `port` | `SPRING_MAIL_HOST` / `SPRING_MAIL_PORT` | `smtp.gmail.com` / `587` (STARTTLS) |
| `spring.mail.username` / `password` | `SPRING_MAIL_USERNAME` / `SPRING_MAIL_PASSWORD` | account + app password |
| `secureedge.integration.email.from` | `EMAIL_FROM` | empty = the username (Gmail sends only from its own account or alias) |
| `secureedge.integration.email.from-name` | `EMAIL_FROM_NAME` | `SecureEdge Lending` |
| `secureedge.alerts.emails` | `OPS_ALERT_EMAILS` | comma-separated ops addresses |

On a developer laptop put them in `config/application-local.yml` (git-ignored). Never commit the password.

## Behaviour

* Plain-text body, attachments as MIME parts. One attempt per call; a failure throws, so the dispatcher
  re-queues the message (attempt count, then FAILED) and ops alerts log the failure.
* Every send is logged in `int_api_log` with `system = 'EMAIL'`, recipient masked (`r***@example.com`),
  subject and attachment count only, no body.
* The mail health check is disabled so an SMTP outage does not mark the app DOWN.
* Gmail limits: about 500 recipients a day for a normal account, 2,000 for Google Workspace. For bulk
  customer reminders use a transactional mail service (SES, SendGrid, Zoho ZeptoMail) or the bank's relay.
