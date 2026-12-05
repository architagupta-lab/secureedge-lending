-- Restructuring, NPA actions (LOSS / write-off), excess refunds.
alter table lms_ledger_entry drop constraint lms_ledger_entry_txn_type_check;
alter table lms_ledger_entry add constraint lms_ledger_entry_txn_type_check check (txn_type in
  ('DISBURSAL','EMI_DUE','RECEIPT','ACCRUAL','CHARGE','WAIVER','REVERSAL','PREPAYMENT','WRITE_OFF','RESTRUCTURE','REFUND'));

alter table lms_installment_due add column settled_by_restructure boolean not null default false;
alter table lms_loan_account add column restructured_on date;
alter table lms_loan_account add column monitoring_until date;
alter table lms_loan_account add column written_off_on date;
alter table lms_loan_account add column written_off_amount numeric(18,2);

create table lms_restructure_request (
    id                      bigint generated always as identity primary key,
    loan_account_id         bigint        not null references lms_loan_account (id),
    roi                     numeric(9,6)  not null,
    amortising_installments int           not null,
    interest_only_months    int           not null check (interest_only_months between 0 and 6),
    reason                  varchar(500)  not null,
    principal_after         numeric(18,2) not null,
    preview_emi             numeric(18,2) not null,
    requested_by            bigint        not null,
    requested_at            timestamptz   not null,
    approved_by             bigint,
    approved_at             timestamptz,
    status                  varchar(10)   not null check (status in ('REQUESTED','APPROVED','REJECTED'))
);

create table lms_npa_action (
    id               bigint generated always as identity primary key,
    loan_account_id  bigint        not null references lms_loan_account (id),
    action           varchar(10)   not null check (action in ('MARK_LOSS','WRITE_OFF')),
    reason           varchar(500)  not null,
    requested_by     bigint        not null,
    requested_at     timestamptz   not null,
    approved_by      bigint,
    approved_at      timestamptz,
    status           varchar(10)   not null check (status in ('REQUESTED','APPROVED','REJECTED'))
);

create table lms_refund (
    id               bigint generated always as identity primary key,
    loan_account_id  bigint        not null references lms_loan_account (id),
    amount           numeric(18,2) not null check (amount > 0),
    status           varchar(10)   not null check (status in ('INITIATED','SUCCESS','FAILED')),
    utr              varchar(40),
    idempotency_key  varchar(80)   not null unique,
    failure_reason   varchar(500),
    requested_by     bigint,
    requested_at     timestamptz   not null,
    completed_at     timestamptz
);

insert into acc_gl_code values
 ('WRITE_OFF_EXPENSE',  '5102001', 'Bad debts written off (P&L)', true),
 ('BAD_DEBT_RECOVERED', '4301001', 'Bad debts recovered (income)', true);

insert into sec_permission (id, code, description) values
 (103, 'LMS_RESTRUCTURE:REQUEST', 'Request a loan restructure'),
 (104, 'LMS_RESTRUCTURE:APPROVE', 'Approve a loan restructure'),
 (105, 'LMS_NPA:REQUEST',         'Request LOSS marking / write-off'),
 (106, 'LMS_NPA:APPROVE',         'Approve LOSS marking / write-off'),
 (107, 'LMS_REFUND:CREATE',       'Refund excess on a closed loan');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('OPERATIONS','LMS_RESTRUCTURE:REQUEST'), ('CREDIT_ANALYST','LMS_RESTRUCTURE:REQUEST'),
  ('SANCTIONING_AUTHORITY','LMS_RESTRUCTURE:APPROVE'),
  ('ACCOUNTS','LMS_NPA:REQUEST'), ('COLLECTION_MANAGER','LMS_NPA:REQUEST'), ('SANCTIONING_AUTHORITY','LMS_NPA:APPROVE'),
  ('OPERATIONS','LMS_REFUND:CREATE')
) on conflict do nothing;
