-- Charges (Blueprint 8.3 lms_charge), NACH presentations (lms_nach_presentation), receipt reversal.
create table lms_charge (
    id               bigint generated always as identity primary key,
    loan_account_id  bigint        not null references lms_loan_account (id),
    charge_code      varchar(30)   not null,
    dedup_key        varchar(80)   not null unique,
    amount           numeric(18,2) not null check (amount >= 0),
    gst              numeric(18,2) not null check (gst >= 0),
    paid             numeric(18,2) not null default 0,
    levied_on        date          not null,
    status           varchar(10)   not null check (status in ('DUE','PAID','WAIVED')),
    version          bigint        not null default 0,
    check (paid <= amount + gst)
);
create index ix_lms_charge_loan on lms_charge (loan_account_id, status);

alter table lms_receipt_allocation add column charge_id bigint references lms_charge (id);

create table lms_receipt_reversal (
    id            bigint generated always as identity primary key,
    receipt_id    bigint        not null unique references lms_receipt (id),
    reason        varchar(300)  not null,
    requested_by  bigint,
    requested_at  timestamptz   not null,
    approved_by   bigint,
    approved_at   timestamptz,
    status        varchar(10)   not null check (status in ('REQUESTED','APPROVED','REJECTED'))
);

create table lms_nach_presentation (
    id                 bigint generated always as identity primary key,
    loan_account_id    bigint        not null references lms_loan_account (id),
    installment_no     int           not null,
    attempt            int           not null,
    umrn               varchar(40)   not null,
    mandate_type       varchar(15),
    amount             numeric(18,2) not null check (amount > 0),
    presentation_date  date          not null,
    batch_ref          varchar(60),
    status             varchar(10)   not null check (status in ('PRESENTED','SUCCESS','BOUNCED')),
    return_reason      varchar(10),
    utr                varchar(40),
    receipt_id         bigint references lms_receipt (id),
    responded_at       timestamptz,
    unique (loan_account_id, installment_no, attempt)
);
create index ix_lms_nach_pending on lms_nach_presentation (status) where status = 'PRESENTED';
