-- Servicing and closure (Blueprint 8.3: lms_modification, lms_closure; foreclosure quotes).
alter table lms_receipt drop constraint if exists lms_receipt_mode_check;

create table lms_foreclosure_quote (
    id                  bigint generated always as identity primary key,
    loan_account_id     bigint        not null references lms_loan_account (id),
    quote_date          date          not null,
    principal           numeric(18,2) not null,
    dues                numeric(18,2) not null,
    charges             numeric(18,2) not null,
    interest_days       int           not null,
    broken_interest     numeric(18,2) not null,
    foreclosure_charge  numeric(18,2) not null,
    foreclosure_gst     numeric(18,2) not null,
    excess              numeric(18,2) not null,
    total               numeric(18,2) not null,
    charge_waived       boolean       not null,
    status              varchar(10)   not null check (status in ('ISSUED','USED','EXPIRED')),
    receipt_id          bigint references lms_receipt (id),
    created_by          bigint,
    created_at          timestamptz   not null default now()
);

create table lms_modification (
    id               bigint generated always as identity primary key,
    loan_account_id  bigint        not null references lms_loan_account (id),
    type             varchar(40)   not null,
    effective_date   date          not null,
    amount           numeric(18,2),
    old_emi          numeric(18,2),
    new_emi          numeric(18,2),
    old_tenure       int,
    new_tenure       int,
    reference        varchar(60),
    created_by       bigint,
    created_at       timestamptz   not null default now()
);

create table lms_closure (
    id                     bigint generated always as identity primary key,
    loan_account_id        bigint        not null unique references lms_loan_account (id),
    closed_on              date          not null,
    reason                 varchar(15)   not null check (reason in ('NORMAL','FORECLOSED','WRITTEN_OFF','SETTLED')),
    noc_document_id        bigint        not null,
    excess_refund          numeric(18,2) not null default 0,
    documents_release_due  date          not null,
    documents_released_on  date,
    released_by            bigint,
    release_remarks        varchar(300)
);

insert into sec_permission (id, code, description) values
 (97, 'LMS_SERVICING:QUOTE',     'Foreclosure quote'),
 (98, 'LMS_SERVICING:FORECLOSE', 'Foreclose a loan'),
 (99, 'LMS_SERVICING:PREPAY',    'Part-prepayment'),
 (100, 'LMS_CLOSURE:DOCS',       'Record release of original documents');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('OPERATIONS','LMS_SERVICING:QUOTE'), ('BRANCH_OFFICER','LMS_SERVICING:QUOTE'), ('ACCOUNTS','LMS_SERVICING:QUOTE'),
  ('OPERATIONS','LMS_SERVICING:FORECLOSE'), ('OPERATIONS','LMS_SERVICING:PREPAY'), ('OPERATIONS','LMS_CLOSURE:DOCS')
) on conflict do nothing;
insert into mst_lookup (type, code, description, sort_order) values ('DOCUMENT_TYPE', 'NOC', 'No-objection certificate', 60);
