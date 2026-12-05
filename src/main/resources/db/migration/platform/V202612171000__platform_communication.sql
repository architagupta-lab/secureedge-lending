-- Communication layer: reminder / collection journeys, channels, conversations and calls (Blueprint 16.4 - 16.7).
-- Guardrails (16.5) are enforced in code; the tables below hold the configuration and the evidence.

-- ---------------------------------------------------------------- journeys (16.7 com_journey / com_journey_step)
create table com_journey (
    code         varchar(30)  primary key,
    name         varchar(100) not null,
    active       boolean      not null default true
);

create table com_journey_step (
    id                 bigint generated always as identity primary key,
    journey_code       varchar(30)  not null references com_journey (code),
    step_no            int          not null,
    trigger            varchar(15)  not null check (trigger in
                         ('DISBURSAL','DUE_MINUS_N','BOUNCE','DPD','PTP_BROKEN','CLOSURE')),
    -- DUE_MINUS_N: N days before the due date; event triggers: delay in days after the event
    offset_days        int          not null default 0 check (offset_days between 0 and 60),
    dpd_from           int,
    dpd_to             int,
    condition          varchar(15)  not null default 'ALWAYS' check (condition in
                         ('ALWAYS','AUTO_DEBIT','NOT_AUTO_DEBIT','HIGH_RISK')),
    channel            varchar(12)  not null check (channel in ('SMS','WHATSAPP','EMAIL','PUSH','VOICE_BOT','HUMAN_CALL')),
    template_code      varchar(40)  not null,
    category           varchar(15)  not null check (category in ('TRANSACTIONAL','REMINDER','RECOVERY','ENGAGEMENT')),
    -- non-mandatory e-mails carry an unsubscribe link and respect the opt-out (16.5)
    mandatory          boolean      not null default true,
    -- VOICE_BOT: VOICE_AGENT switch; others: EMI_REMINDER_ORCHESTRATION picks the send hour when ON
    ai_enabled         boolean      not null default false,
    hours_from         time         not null default '09:00',
    hours_to           time         not null default '19:00',
    -- DPD steps: minimum days between repeats of this step for the same loan (0 = once per overdue episode)
    frequency_cap      int          not null default 0 check (frequency_cap >= 0),
    fallback_channel   varchar(12)  check (fallback_channel in ('SMS','WHATSAPP','EMAIL','PUSH','HUMAN_CALL')),
    fallback_template  varchar(40),
    active             boolean      not null default true,
    updated_by         bigint,
    updated_at         timestamptz,
    unique (journey_code, step_no),
    check (hours_from < hours_to),
    check (trigger <> 'DPD' or (dpd_from is not null and dpd_to is not null and dpd_from between 1 and dpd_to)),
    check ((fallback_channel is null) = (fallback_template is null))
);

-- per customer, per channel (16.5 frequency caps); TRANSACTIONAL messages are not counted against the cap
create table com_frequency_cap (
    channel     varchar(12) primary key,
    per_day     int         not null check (per_day > 0),
    per_week    int         not null check (per_week >= per_day)
);
insert into com_frequency_cap values
 ('SMS', 2, 6), ('WHATSAPP', 2, 6), ('EMAIL', 2, 5), ('PUSH', 2, 6), ('VOICE_BOT', 1, 3);

-- ---------------------------------------------------------------- templates and scripts (versioned, approved)
-- WhatsApp outside the 24 h session only with Meta-approved templates (provider_template_id); SMS templates are the
-- DLT-registered ones in templates/notifications/sms_en.properties.
create table com_template (
    code                  varchar(40)  not null,
    channel               varchar(12)  not null check (channel in ('WHATSAPP','EMAIL','PUSH')),
    language              varchar(5)   not null,
    subject               varchar(200),
    body                  varchar(2000) not null,
    provider_template_id  varchar(80),
    approved              boolean      not null default false,
    primary key (code, channel, language),
    check (channel <> 'WHATSAPP' or not approved or provider_template_id is not null)
);

create table com_script (
    id            bigint generated always as identity primary key,
    code          varchar(40)  not null,
    version       int          not null,
    language      varchar(5)   not null,
    purpose       varchar(15)  not null check (purpose in ('REMINDER','RECOVERY')),
    body          varchar(4000) not null,
    status        varchar(10)  not null check (status in ('DRAFT','PENDING','APPROVED','RETIRED')),
    maker_id      bigint,
    checker_id    bigint,
    created_at    timestamptz  not null default now(),
    approved_at   timestamptz,
    unique (code, language, version)
);
create unique index ux_com_script_approved on com_script (code, language) where status = 'APPROVED';

-- ---------------------------------------------------------------- per-customer preferences and consents
create table com_preference (
    customer_id             bigint       primary key,
    language                varchar(5)   not null default 'en',
    whatsapp_opt_in         boolean      not null default false,
    whatsapp_opt_in_at      timestamptz,
    whatsapp_opt_in_source  varchar(30),
    wa_session_until        timestamptz,
    voice_bot_opt_out       boolean      not null default false,   -- "stop calls" (automated calls)
    email_opt_out           boolean      not null default false,   -- non-mandatory e-mails only
    ai_consent              boolean      not null default false,   -- DPDP consent for AI processing (16.5)
    ai_consent_at           timestamptz,
    push_token_enc          varchar(600),
    updated_by              bigint,
    updated_at              timestamptz  not null default now()
);

-- dispute / complaint / "talk to a human": automated collection communication paused (16.5)
create table com_pause (
    id               bigint generated always as identity primary key,
    loan_account_id  bigint       not null,
    reason           varchar(20)  not null check (reason in ('DISPUTE','COMPLAINT','HUMAN_REQUESTED','OTHER')),
    remarks          varchar(500),
    status           varchar(10)  not null check (status in ('ACTIVE','RESOLVED')),
    paused_at        timestamptz  not null,
    paused_until     date,
    raised_by        bigint,
    resolved_by      bigint,
    resolved_at      timestamptz,
    resolution       varchar(500)
);
create index ix_com_pause_loan on com_pause (loan_account_id) where status = 'ACTIVE';

-- ---------------------------------------------------------------- messages (16.7 com_message)
create table com_message (
    id                 bigint generated always as identity primary key,
    loan_account_id    bigint,
    customer_id        bigint       not null,
    step_id            bigint       references com_journey_step (id),
    dedupe_key         varchar(120) not null unique,
    channel            varchar(12)  not null,
    template_code      varchar(40)  not null,
    category           varchar(15)  not null,
    mandatory          boolean      not null default true,
    language           varchar(5),
    params             jsonb        not null default '{}'::jsonb,
    attachment_doc_ids varchar(100),
    send_on            date         not null,
    send_from          time         not null,
    send_to            time         not null,
    expires_on         date         not null,
    status             varchar(12)  not null check (status in
                         ('QUEUED','SENT','DELIVERED','READ','REPLIED','FAILED','SUPPRESSED','EXPIRED')),
    status_reason      varchar(60),
    attempts           int          not null default 0,
    dest_masked        varchar(60),
    dest_hash          varchar(64),
    provider_ref       varchar(80),
    content_masked     varchar(2000),
    ai_inference_id    bigint,
    created_at         timestamptz  not null default now(),
    sent_at            timestamptz,
    delivered_at       timestamptz,
    read_at            timestamptz,
    reply              varchar(500)
);
create index ix_com_message_due on com_message (send_on) where status = 'QUEUED';
create index ix_com_message_loan on com_message (loan_account_id, created_at);
create index ix_com_message_customer_sent on com_message (customer_id, channel, sent_at);
create index ix_com_message_step_loan on com_message (step_id, loan_account_id, created_at);
create index ix_com_message_provider on com_message (provider_ref);
create index ix_com_message_dest on com_message (dest_hash, sent_at);

-- ---------------------------------------------------------------- calls (16.7 com_call) - bot and human
create table com_call (
    id                 bigint generated always as identity primary key,
    loan_account_id    bigint       not null,
    customer_id        bigint       not null,
    message_id         bigint       references com_message (id),
    agent_type         varchar(5)   not null check (agent_type in ('AI','HUMAN')),
    agent_id           bigint,
    script_code        varchar(40),
    script_version     int,
    provider_call_id   varchar(80)  unique,
    status             varchar(10)  not null check (status in ('PLACED','COMPLETED','FAILED')),
    start_at           timestamptz  not null,
    end_at             timestamptz,
    outcome            varchar(30),
    ptp_date           date,
    ptp_amount         numeric(18,2),
    recording_key      varchar(200),
    transcript_key     varchar(200),
    sentiment          varchar(10),
    compliance_flags   varchar(300),
    retain_until       date
);
create index ix_com_call_loan on com_call (loan_account_id, start_at);
create index ix_com_call_retention on com_call (retain_until) where recording_key is not null;

-- ---------------------------------------------------------------- conversations (bot sessions, inbound replies)
create table com_conversation (
    id                 bigint generated always as identity primary key,
    customer_id        bigint,
    loan_account_id    bigint,
    channel            varchar(12)  not null,
    direction          varchar(3)   not null check (direction in ('IN','OUT')),
    text_masked        varchar(1000),
    intent             varchar(20),
    handled_by         varchar(10),
    ai_inference_id    bigint,
    provider_ref       varchar(80)  unique,
    at                 timestamptz  not null
);
create index ix_com_conversation_loan on com_conversation (loan_account_id, at);

-- ---------------------------------------------------------------- UPI payment links (bounce / overdue journeys)
create table com_payment_link (
    link_id            varchar(60)  primary key,
    loan_account_id    bigint       not null,
    loan_no            varchar(40)  not null,
    amount             numeric(18,2) not null check (amount > 0),
    url                varchar(300) not null,
    status             varchar(10)  not null check (status in ('ACTIVE','PAID','EXPIRED')),
    expires_on         date         not null,
    receipt_no         varchar(40),
    created_at         timestamptz  not null default now(),
    paid_at            timestamptz
);
create index ix_com_payment_link_loan on com_payment_link (loan_account_id);

-- ---------------------------------------------------------------- default journey (Blueprint 16.4 table)
insert into com_journey values ('STANDARD', 'Standard retail EMI journey', true);
insert into com_journey_step (journey_code, step_no, trigger, offset_days, dpd_from, dpd_to, condition, channel, template_code,
    category, mandatory, ai_enabled, hours_from, hours_to, frequency_cap, fallback_channel, fallback_template) values
 -- disbursal day: welcome on WhatsApp + e-mail (schedule, KFS copy) + SMS
 ('STANDARD', 10, 'DISBURSAL',   0, null, null, 'ALWAYS',      'SMS',       'LOAN_DISBURSED',      'TRANSACTIONAL', true,  false, '00:00', '23:59', 0, null, null),
 ('STANDARD', 11, 'DISBURSAL',   0, null, null, 'ALWAYS',      'WHATSAPP',  'WELCOME_LOAN',        'TRANSACTIONAL', true,  false, '08:00', '19:00', 0, null, null),
 ('STANDARD', 12, 'DISBURSAL',   0, null, null, 'ALWAYS',      'EMAIL',     'WELCOME_LOAN',        'TRANSACTIONAL', true,  false, '00:00', '23:59', 0, null, null),
 -- due - 7: WhatsApp (SMS if not opted in); balance nudge for NACH / CASA debit is in the text
 ('STANDARD', 20, 'DUE_MINUS_N', 7, null, null, 'ALWAYS',      'WHATSAPP',  'EMI_REMINDER',        'REMINDER',      true,  true,  '09:00', '19:00', 0, 'SMS', 'EMI_REMINDER'),
 -- due - 3: WhatsApp + e-mail with payment link; voice bot for high bounce-risk
 ('STANDARD', 30, 'DUE_MINUS_N', 3, null, null, 'ALWAYS',      'WHATSAPP',  'EMI_REMINDER_LINK',   'REMINDER',      true,  true,  '09:00', '19:00', 0, 'SMS', 'EMI_REMINDER'),
 ('STANDARD', 31, 'DUE_MINUS_N', 3, null, null, 'ALWAYS',      'EMAIL',     'EMI_REMINDER_LINK',   'REMINDER',      true,  false, '09:00', '19:00', 0, null, null),
 ('STANDARD', 32, 'DUE_MINUS_N', 3, null, null, 'HIGH_RISK',   'VOICE_BOT', 'EMI_REMINDER_CALL',   'REMINDER',      true,  true,  '10:00', '18:00', 0, null, null),
 -- due - 1: SMS / push for high bounce-risk
 ('STANDARD', 40, 'DUE_MINUS_N', 1, null, null, 'HIGH_RISK',   'SMS',       'EMI_DUE_TOMORROW',    'REMINDER',      true,  false, '09:00', '19:00', 0, null, null),
 ('STANDARD', 41, 'DUE_MINUS_N', 1, null, null, 'HIGH_RISK',   'PUSH',      'EMI_DUE_TOMORROW',    'REMINDER',      true,  false, '09:00', '19:00', 0, null, null),
 -- bounce: SMS + WhatsApp (UPI link, reply with a promise) + voice bot (PTP capture)
 ('STANDARD', 50, 'BOUNCE',      0, null, null, 'ALWAYS',      'SMS',       'NACH_BOUNCED',        'RECOVERY',      true,  false, '08:00', '19:00', 0, null, null),
 ('STANDARD', 51, 'BOUNCE',      0, null, null, 'ALWAYS',      'WHATSAPP',  'BOUNCE_PAY_LINK',     'RECOVERY',      true,  false, '08:00', '19:00', 0, null, null),
 ('STANDARD', 52, 'BOUNCE',      0, null, null, 'ALWAYS',      'VOICE_BOT', 'BOUNCE_CALL',         'RECOVERY',      true,  true,  '10:00', '18:00', 0, 'HUMAN_CALL', 'BOUNCE_CALL'),
 -- DPD 1-30: missed-EMI SMS once, voice bot + WhatsApp every 3 days, SMS weekly
 ('STANDARD', 60, 'DPD',         0, 1,    1,    'ALWAYS',      'SMS',       'EMI_MISSED',          'RECOVERY',      true,  false, '09:00', '19:00', 0, null, null),
 ('STANDARD', 61, 'DPD',         0, 2,    30,   'ALWAYS',      'WHATSAPP',  'OVERDUE_REMINDER',    'RECOVERY',      true,  false, '09:00', '19:00', 3, null, null),
 ('STANDARD', 62, 'DPD',         0, 2,    30,   'ALWAYS',      'VOICE_BOT', 'OVERDUE_CALL',        'RECOVERY',      true,  true,  '10:00', '18:00', 3, null, null),
 ('STANDARD', 63, 'DPD',         0, 2,    30,   'ALWAYS',      'SMS',       'COLLECTION_REMINDER', 'RECOVERY',      true,  false, '09:00', '19:00', 7, null, null),
 -- broken promise: tele-caller follow-up
 ('STANDARD', 65, 'PTP_BROKEN',  0, null, null, 'ALWAYS',      'HUMAN_CALL','BROKEN_PTP_FOLLOWUP', 'RECOVERY',      true,  false, '08:00', '19:00', 0, null, null),
 -- DPD 31-60: human tele-calling (collections) + bot
 ('STANDARD', 70, 'DPD',         0, 31,   60,   'ALWAYS',      'VOICE_BOT', 'OVERDUE_CALL',        'RECOVERY',      true,  true,  '10:00', '18:00', 5, null, null),
 ('STANDARD', 71, 'DPD',         0, 31,   60,   'ALWAYS',      'SMS',       'COLLECTION_REMINDER', 'RECOVERY',      true,  false, '09:00', '19:00', 7, null, null),
 -- DPD 61-90: field visit (collections); written reminders continue
 ('STANDARD', 80, 'DPD',         0, 61,   90,   'ALWAYS',      'SMS',       'COLLECTION_REMINDER', 'RECOVERY',      true,  false, '09:00', '19:00', 7, null, null),
 ('STANDARD', 81, 'DPD',         0, 61,   90,   'ALWAYS',      'WHATSAPP',  'OVERDUE_REMINDER',    'RECOVERY',      true,  false, '09:00', '19:00', 7, null, null),
 -- DPD 90+: legal / field only - no bot calls (enforced in code as well)
 ('STANDARD', 90, 'DPD',         0, 91,   100000, 'ALWAYS',    'SMS',       'COLLECTION_REMINDER', 'RECOVERY',      true,  false, '09:00', '19:00', 15, null, null),
 -- closure: NOC on WhatsApp + e-mail, SMS, document-return reminder, feedback
 ('STANDARD', 100, 'CLOSURE',    0, null, null, 'ALWAYS',      'SMS',       'LOAN_CLOSED',         'TRANSACTIONAL', true,  false, '00:00', '23:59', 0, null, null),
 ('STANDARD', 101, 'CLOSURE',    0, null, null, 'ALWAYS',      'WHATSAPP',  'LOAN_CLOSED_NOC',     'TRANSACTIONAL', true,  false, '08:00', '19:00', 0, null, null),
 ('STANDARD', 102, 'CLOSURE',    0, null, null, 'ALWAYS',      'EMAIL',     'LOAN_CLOSED_NOC',     'TRANSACTIONAL', true,  false, '00:00', '23:59', 0, null, null),
 ('STANDARD', 103, 'CLOSURE',    7, null, null, 'ALWAYS',      'SMS',       'DOCUMENT_RETURN',     'TRANSACTIONAL', true,  false, '09:00', '19:00', 0, null, null),
 ('STANDARD', 104, 'CLOSURE',    2, null, null, 'ALWAYS',      'EMAIL',     'FEEDBACK',            'ENGAGEMENT',    false, false, '09:00', '19:00', 0, null, null);

insert into com_template (code, channel, language, subject, body, provider_template_id, approved) values
 ('WELCOME_LOAN', 'WHATSAPP', 'en', null,
  'Welcome to {bank}! Your loan {loanNo} of Rs {amount} is disbursed. EMI Rs {emi} is due on the {emiDay} of every month from {firstEmiDate}. Reply HELP for options.',
  'se_welcome_loan_v1', true),
 ('WELCOME_LOAN', 'EMAIL', 'en', 'Your loan {loanNo} is disbursed',
  'Dear {name},\n\nYour loan {loanNo} of Rs {amount} has been disbursed. Your EMI of Rs {emi} starts on {firstEmiDate} and ends on {maturityDate}.\nA copy of your Key Fact Statement is attached. Your repayment schedule is available from your branch or online.\n\n{bank}',
  null, true),
 ('EMI_REMINDER', 'WHATSAPP', 'en', null,
  'Reminder from {bank}: EMI of Rs {amount} for loan {loanNo} is due on {dueDate} and {how}.', 'se_emi_reminder_v1', true),
 ('EMI_REMINDER', 'WHATSAPP', 'hi', null,
  '{bank} अनुस्मारक: ऋण {loanNo} की Rs {amount} की EMI {dueDate} को देय है। कृपया खाते में पर्याप्त राशि रखें।', 'se_emi_reminder_hi_v1', true),
 ('EMI_REMINDER_LINK', 'WHATSAPP', 'en', null,
  '{bank}: EMI of Rs {amount} for loan {loanNo} is due on {dueDate}. Pay now by UPI: {payLink}', 'se_emi_reminder_link_v1', true),
 ('EMI_REMINDER_LINK', 'EMAIL', 'en', 'EMI due on {dueDate} for loan {loanNo}',
  'Dear {name},\n\nYour EMI of Rs {amount} for loan {loanNo} is due on {dueDate} and {how}.\nYou can also pay by UPI: {payLink}\n\n{bank}', null, true),
 ('EMI_DUE_TOMORROW', 'PUSH', 'en', 'EMI due tomorrow',
  'Rs {amount} for loan {loanNo} is due on {dueDate}. Tap to pay by UPI.', null, true),
 ('BOUNCE_PAY_LINK', 'WHATSAPP', 'en', null,
  '{bank}: your EMI of Rs {amount} for loan {loanNo} was returned unpaid. Pay by UPI: {payLink} or reply PROMISE <date> <amount>. Reply AGENT to talk to a person. Grievance: {grievance}',
  'se_bounce_pay_link_v1', true),
 ('OVERDUE_REMINDER', 'WHATSAPP', 'en', null,
  '{bank}: loan {loanNo} has Rs {amount} overdue. Pay by UPI: {payLink}. Reply PROMISE <date> <amount>, AGENT for a person, or DISPUTE if you disagree. Grievance: {grievance}',
  'se_overdue_reminder_v1', true),
 ('LOAN_CLOSED_NOC', 'WHATSAPP', 'en', null,
  '{bank}: loan {loanNo} is closed. Your No Objection Certificate is ready; original documents will be returned by {releaseDue}.',
  'se_loan_closed_v1', true),
 ('LOAN_CLOSED_NOC', 'EMAIL', 'en', 'Loan {loanNo} closed - No Objection Certificate',
  'Dear {name},\n\nYour loan {loanNo} is closed. The No Objection Certificate is attached. Original documents will be returned and charges removed by {releaseDue}.\n\n{bank}',
  null, true),
 ('FEEDBACK', 'EMAIL', 'en', 'How did we do?',
  'Dear {name},\n\nThank you for banking with {bank}. Please tell us about your loan experience by replying to this e-mail.\n\n{bank}',
  null, true);

-- seeded voice scripts are approved by change control (maker / checker recorded as system)
insert into com_script (code, version, language, purpose, body, status, maker_id, checker_id, approved_at) values
 ('EMI_REMINDER_CALL', 1, 'en', 'REMINDER',
  '{disclosure} Your EMI of Rupees {amount} for loan {loanNo} is due on {dueDate}. Please keep sufficient balance in your account. {optOut}',
  'APPROVED', 0, 0, now()),
 ('BOUNCE_CALL', 1, 'en', 'RECOVERY',
  '{disclosure} Your EMI of Rupees {amount} for loan {loanNo} could not be collected. Can you tell us when you will pay? You can also pay through the UPI link sent to you. {optOut} {grievance}',
  'APPROVED', 0, 0, now()),
 ('OVERDUE_CALL', 1, 'en', 'RECOVERY',
  '{disclosure} Your loan {loanNo} has Rupees {amount} overdue. Can you tell us when you will pay? {optOut} {grievance}',
  'APPROVED', 0, 0, now());

insert into sec_permission (id, code, description) values
 (130, 'COMMUNICATION:VIEW',   'View customer communication history, calls and preferences'),
 (131, 'COMMUNICATION:MANAGE', 'Change customer communication preferences and pause / resume automated collection'),
 (132, 'COMMUNICATION:CONFIG', 'Configure journeys and approve call scripts');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('OPERATIONS','COMMUNICATION:VIEW'), ('OPERATIONS','COMMUNICATION:MANAGE'),
  ('COLLECTION_MANAGER','COMMUNICATION:VIEW'), ('COLLECTION_MANAGER','COMMUNICATION:MANAGE'),
  ('BRANCH_OFFICER','COMMUNICATION:VIEW'), ('BRANCH_OFFICER','COMMUNICATION:MANAGE'),
  ('AUDITOR','COMMUNICATION:VIEW'),
  ('ADMIN','COMMUNICATION:VIEW'), ('ADMIN','COMMUNICATION:CONFIG')
) on conflict do nothing;
