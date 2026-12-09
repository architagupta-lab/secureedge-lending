-- Task 32: manual charges with maker-checker, and document copies issued to the customer (free quota, then a charge).

create table lms_charge_request (
    id                bigint generated always as identity primary key,
    loan_account_id   bigint        not null references lms_loan_account (id),
    charge_code       varchar(30)   not null,
    base_amount       numeric(18,2) check (base_amount >= 0),
    amount            numeric(18,2) not null check (amount >= 0),
    gst               numeric(18,2) not null check (gst >= 0),
    reason            varchar(500)  not null,
    status            varchar(10)   not null check (status in ('REQUESTED','APPROVED','REJECTED')),
    requested_by      bigint        not null,
    requested_at      timestamptz   not null,
    decided_by        bigint,
    decided_at        timestamptz,
    decision_remarks  varchar(500),
    charge_id         bigint        references lms_charge (id)
);
create index ix_lms_charge_request_loan on lms_charge_request (loan_account_id, status);
create index ix_lms_charge_request_charge on lms_charge_request (charge_id);
create unique index ux_lms_charge_request_open on lms_charge_request (loan_account_id, charge_code) where status = 'REQUESTED';

create table lms_document_issue (
    id                bigint generated always as identity primary key,
    loan_account_id   bigint        not null references lms_loan_account (id),
    document_type     varchar(25)   not null check (document_type in ('NOC','SOA','INTEREST_CERTIFICATE','REPAYMENT_SCHEDULE')),
    financial_year    varchar(7)    not null,              -- e.g. 2027-28 (April to March)
    copy_no           int           not null,              -- 1 = first copy issued in that financial year
    free              boolean       not null,
    charge_code       varchar(30),
    charge_id         bigint        references lms_charge (id),
    fee_amount        numeric(18,2) not null default 0,    -- amount + GST of the fee for this copy
    collect_at_counter boolean      not null default false, -- closed loan: fee taken at the counter, not on the loan
    remarks           varchar(300),
    issued_by         bigint        not null,
    issued_on         date          not null,
    created_at        timestamptz   not null default now(),
    unique (loan_account_id, document_type, financial_year, copy_no)
);
create index ix_lms_document_issue_loan on lms_document_issue (loan_account_id, document_type, financial_year);
create index ix_lms_document_issue_charge on lms_document_issue (charge_id);

insert into sec_permission (id, code, description) values
 (143, 'LMS_CHARGE:REQUEST', 'Request a manual charge on a loan (maker)'),
 (144, 'LMS_CHARGE:APPROVE', 'Approve or reject a manual charge (checker)'),
 (145, 'LMS_DOCUMENT:ISSUE', 'Issue a document copy (NOC, statement, certificate, schedule) to the customer');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('OPERATIONS','LMS_CHARGE:REQUEST'), ('BRANCH_OFFICER','LMS_CHARGE:REQUEST'),
  ('ACCOUNTS','LMS_CHARGE:APPROVE'), ('SANCTIONING_AUTHORITY','LMS_CHARGE:APPROVE'),
  ('OPERATIONS','LMS_DOCUMENT:ISSUE'), ('BRANCH_OFFICER','LMS_DOCUMENT:ISSUE')
) on conflict do nothing;
