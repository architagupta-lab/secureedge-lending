-- DPDP Act 2023 / DPDP Rules 2025: privacy notice, consent register, data principal requests (platform/privacy).

-- Purposes personal data is processed for, each with its own consent.
create table prv_purpose (
    code          varchar(30)  primary key,
    description   varchar(300) not null,
    -- false = needed to provide the loan (e.g. KYC under RBI KYC directions): it cannot be withdrawn while the loan runs
    withdrawable  boolean      not null,
    sort_order    int          not null default 0,
    active        boolean      not null default true
);
insert into prv_purpose (code, description, withdrawable, sort_order) values
 ('KYC_VERIFICATION', 'Verify identity, PAN, bank account and address (RBI KYC directions)', false, 1),
 ('BUREAU_PULL',      'Fetch the credit report from a credit information company to assess the loan', true, 2),
 ('AI_PROCESSING',    'Use automated / AI tools for reminders, chat and call assistance', true, 3),
 ('WHATSAPP',         'Send service messages on WhatsApp', true, 4),
 ('MARKETING',        'Send offers for other products', true, 5);

-- Versioned privacy notice per language. A new version is a new row; old versions stay for the record.
create table prv_notice (
    id             bigint generated always as identity primary key,
    version        int           not null,
    language       varchar(5)    not null check (language in ('en','hi')),
    title          varchar(200)  not null,
    body           text          not null,
    -- true = draft text shipped with the software: the bank's approved notice must replace it before go-live
    placeholder    boolean       not null default false,
    effective_from date          not null,
    created_at     timestamptz   not null default now(),
    created_by     bigint,
    unique (version, language)
);

-- The customer was shown / given the notice (before any consent).
create table prv_notice_ack (
    id              bigint generated always as identity primary key,
    customer_id     bigint       not null,
    notice_version  int          not null,
    language        varchar(5)   not null,
    mode            varchar(20)  not null check (mode in ('OTP','SIGNED_FORM','DIGITAL')),
    reference       varchar(100),
    application_id  bigint,
    captured_by     bigint,
    acknowledged_at timestamptz  not null
);
create index ix_prv_notice_ack_customer on prv_notice_ack (customer_id, notice_version);

-- Consent register: one row per consent given; withdrawal closes the row (never deleted).
create table prv_consent (
    id              bigint generated always as identity primary key,
    customer_id     bigint       not null,
    purpose         varchar(30)  not null references prv_purpose (code),
    status          varchar(10)  not null check (status in ('GIVEN','WITHDRAWN')),
    mode            varchar(20)  not null check (mode in ('OTP','SIGNED_FORM','DIGITAL')),
    reference       varchar(100),
    notice_version  int,
    application_id  bigint,
    source          varchar(20)  not null default 'REGISTER',   -- REGISTER | LOS (bureau consent captured in credit)
    given_at        timestamptz  not null,
    given_by        bigint,
    withdrawn_at    timestamptz,
    withdrawn_by    bigint,
    withdraw_reason varchar(300)
);
create index ix_prv_consent_customer on prv_consent (customer_id, purpose, given_at desc);

-- Data principal requests (access, correction, erasure, grievance, nomination), tracked against a due date.
create table prv_request (
    id            bigint generated always as identity primary key,
    request_no    varchar(30)   not null unique,
    customer_id   bigint        not null,
    type          varchar(20)   not null check (type in ('ACCESS','CORRECTION','ERASURE','GRIEVANCE','NOMINATION')),
    channel       varchar(20)   not null check (channel in ('BRANCH','EMAIL','PHONE','LETTER','ONLINE')),
    details       varchar(2000) not null,
    status        varchar(15)   not null check (status in ('OPEN','COMPLETED','REJECTED')),
    received_at   timestamptz   not null,
    due_at        timestamptz   not null,
    created_by    bigint,
    summary_doc_id bigint,
    resolution    varchar(2000),
    decided_by    bigint,
    decided_at    timestamptz
);
create index ix_prv_request_customer on prv_request (customer_id);
create index ix_prv_request_open on prv_request (due_at) where status = 'OPEN';
create sequence prv_request_seq;

-- Draft notice (version 1). Replace with the bank's approved text (POST /api/v1/admin/privacy/notices) before go-live.
insert into prv_notice (version, language, title, body, placeholder, effective_from) values
 (1, 'en', 'How we use your personal data',
  'We collect your name, date of birth, PAN, mobile, e-mail, address, income, bank account and documents to process your loan '
  || 'application and to service your loan. We use them for: identity and KYC checks; fetching your credit report (with your '
  || 'consent); deciding and servicing the loan; reminders and collection as permitted by RBI; and, only with your consent, '
  || 'automated assistance, WhatsApp messages and offers. We share them only with service providers who act for us (identity '
  || 'verification, credit bureau, SMS / e-mail, eSign, payment and banking partners) and with regulators when the law requires. '
  || 'You may withdraw a consent at any time as easily as you gave it; ask for a summary of your data, its correction or erasure '
  || '(subject to the records we must keep by law); nominate a person; and raise a grievance with our Grievance Officer. If you are '
  || 'not satisfied, you may complain to the Data Protection Board of India.', true, date '2026-01-01'),
 (1, 'hi', 'हम आपके व्यक्तिगत डेटा का उपयोग कैसे करते हैं',
  'आपके ऋण आवेदन और ऋण सेवा के लिए हम आपका नाम, जन्म तिथि, PAN, मोबाइल, ई-मेल, पता, आय, बैंक खाता और दस्तावेज़ लेते हैं। '
  || 'इनका उपयोग पहचान और KYC जांच, आपकी सहमति से क्रेडिट रिपोर्ट लेने, ऋण निर्णय और सेवा, तथा RBI के नियमों के अनुसार रिमाइंडर और '
  || 'वसूली के लिए होता है; स्वचालित सहायता, WhatsApp संदेश और ऑफ़र केवल आपकी सहमति से। आप कभी भी सहमति वापस ले सकते हैं, अपने डेटा '
  || 'का सारांश, सुधार या मिटाने का अनुरोध कर सकते हैं (कानूनन रखे जाने वाले रिकॉर्ड को छोड़कर), नामांकन कर सकते हैं और हमारे शिकायत '
  || 'अधिकारी से शिकायत कर सकते हैं। संतुष्ट न होने पर आप भारतीय डेटा संरक्षण बोर्ड में शिकायत कर सकते हैं।', true, date '2026-01-01');

insert into sec_permission (id, code, description) values
 (300, 'PRIVACY:VIEW',         'See a customer''s privacy notice acknowledgements, consents and data requests'),
 (301, 'PRIVACY:CONSENT',      'Record the privacy notice and consents; record a withdrawal'),
 (302, 'PRIVACY:REQUEST',      'Log a data principal request (access, correction, erasure, grievance, nomination)'),
 (303, 'PRIVACY:DECIDE',       'Close a data principal request (not the officer who logged it)'),
 (304, 'PRIVACY:NOTICE_ADMIN', 'Publish a new version of the privacy notice');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('BRANCH_OFFICER','PRIVACY:VIEW'), ('BRANCH_OFFICER','PRIVACY:CONSENT'), ('BRANCH_OFFICER','PRIVACY:REQUEST'),
  ('BC_AGENT','PRIVACY:VIEW'), ('BC_AGENT','PRIVACY:CONSENT'),
  ('CREDIT_ANALYST','PRIVACY:VIEW'),
  ('OPERATIONS','PRIVACY:VIEW'), ('OPERATIONS','PRIVACY:REQUEST'), ('OPERATIONS','PRIVACY:DECIDE'),
  ('ADMIN','PRIVACY:VIEW'), ('ADMIN','PRIVACY:DECIDE'), ('ADMIN','PRIVACY:NOTICE_ADMIN'),
  ('AUDITOR','PRIVACY:VIEW')
) on conflict do nothing;

insert into mst_lookup (type, code, description, sort_order) values
 ('DOCUMENT_TYPE', 'DATA_SUMMARY', 'Personal data summary for a DPDP access request (system generated)', 60)
on conflict do nothing;
