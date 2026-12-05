-- LMS core (Blueprint 8.3): loan account, immutable ledger, schedule, dues, accrual, DPD, disbursal, receipts.
create sequence lms_loan_seq;
create sequence lms_receipt_seq;

create table lms_loan_account (
    id                 bigint generated always as identity primary key,
    loan_no            varchar(40)   not null unique,
    application_id     bigint        not null unique,
    sanction_id        bigint        not null,
    customer_id        bigint        not null,
    product_id         bigint        not null,
    product_code       varchar(30)   not null,
    branch_id          bigint        not null,
    sanctioned_amount  numeric(18,2) not null,
    disbursed_amount   numeric(18,2) not null default 0,
    roi                numeric(9,6)  not null,
    tenure_months      int           not null,
    emi_amount         numeric(18,2) not null,
    processing_fee     numeric(18,2) not null,
    fee_gst            numeric(18,2) not null,
    emi_day            int           not null check (emi_day between 1 and 31),
    first_emi_date     date,
    maturity_date      date,
    schedule_version   int           not null default 0,
    status             varchar(25)   not null,
    asset_class        varchar(15)   not null,
    dpd                int           not null default 0,
    npa_date           date,
    cbs_account_no     varchar(30),
    mandate_type       varchar(15),
    umrn               varchar(40),
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);
create index ix_lms_loan_account_status on lms_loan_account (status, branch_id);
create index ix_lms_loan_account_dpd on lms_loan_account (dpd) where dpd > 0;

create table lms_ledger_entry (
    id               bigint generated always as identity primary key,
    loan_account_id  bigint        not null references lms_loan_account (id),
    txn_no           varchar(60)   not null,
    txn_type         varchar(15)   not null check (txn_type in ('DISBURSAL','EMI_DUE','RECEIPT','ACCRUAL','CHARGE','WAIVER','REVERSAL','PREPAYMENT','WRITE_OFF')),
    component        varchar(10)   not null check (component in ('PRINCIPAL','INTEREST','CHARGE','EXCESS')),
    dr_cr            varchar(2)    not null check (dr_cr in ('DR','CR')),
    amount           numeric(18,2) not null check (amount > 0),
    value_date       date          not null,
    posting_date     date          not null,
    reversal_of      bigint references lms_ledger_entry (id),
    ref_no           varchar(100),
    installment_no   int,
    created_at       timestamptz   not null
);
create index ix_lms_ledger_loan on lms_ledger_entry (loan_account_id, component);

create table lms_repayment_schedule (
    id                 bigint generated always as identity primary key,
    loan_account_id    bigint        not null references lms_loan_account (id),
    schedule_version   int           not null,
    installment_no     int           not null,
    due_date           date          not null,
    opening_principal  numeric(18,2) not null,
    principal          numeric(18,2) not null,
    interest           numeric(18,2) not null,
    emi                numeric(18,2) not null,
    closing_principal  numeric(18,2) not null,
    unique (loan_account_id, schedule_version, installment_no)
);
create index ix_lms_schedule_due on lms_repayment_schedule (due_date);

create table lms_installment_due (
    id               bigint generated always as identity primary key,
    loan_account_id  bigint        not null references lms_loan_account (id),
    installment_no   int           not null,
    due_date         date          not null,
    principal_due    numeric(18,2) not null,
    interest_due     numeric(18,2) not null,
    principal_paid   numeric(18,2) not null default 0,
    interest_paid    numeric(18,2) not null default 0,
    fully_paid_date  date,
    version          bigint        not null default 0,
    unique (loan_account_id, installment_no),
    check (principal_paid <= principal_due and interest_paid <= interest_due)
);

create table lms_interest_accrual (
    id                 bigint generated always as identity primary key,
    loan_account_id    bigint        not null references lms_loan_account (id),
    accrual_date       date          not null,
    opening_principal  numeric(18,2) not null,
    rate               numeric(9,6)  not null,
    amount             numeric(18,2) not null,
    cumulative         numeric(18,2) not null,
    unique (loan_account_id, accrual_date)
);

create table cfg_dpd_bucket (
    bucket    varchar(10) primary key,
    from_dpd  int not null,
    to_dpd    int not null
);
insert into cfg_dpd_bucket values ('CURRENT', 0, 0), ('1-30', 1, 30), ('31-60', 31, 60), ('61-90', 61, 90), ('90+', 91, 100000);

create table lms_dpd_history (
    id               bigint generated always as identity primary key,
    loan_account_id  bigint        not null references lms_loan_account (id),
    business_date    date          not null,
    dpd              int           not null,
    bucket           varchar(10)   not null,
    overdue_amount   numeric(18,2) not null,
    unique (loan_account_id, business_date)
);

create table lms_disbursal (
    id                   bigint generated always as identity primary key,
    loan_account_id      bigint        not null references lms_loan_account (id),
    tranche_no           int           not null,
    amount               numeric(18,2) not null check (amount > 0),
    deducted_fee         numeric(18,2) not null,
    deducted_gst         numeric(18,2) not null,
    mode                 varchar(10)   not null,
    beneficiary_account  varchar(200)  not null,     -- encrypted
    ifsc                 varchar(11)   not null,
    status               varchar(10)   not null check (status in ('INITIATED','SUCCESS','FAILED')),
    utr                  varchar(40),
    value_date           date,
    idempotency_key      varchar(80)   not null unique,
    failure_reason       varchar(500),
    requested_by         bigint,
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);
create unique index ux_lms_disbursal_in_flight on lms_disbursal (loan_account_id) where status = 'INITIATED';

create table lms_receipt (
    id               bigint generated always as identity primary key,
    receipt_no       varchar(40)   not null unique,
    loan_account_id  bigint        not null references lms_loan_account (id),
    mode             varchar(10)   not null,
    amount           numeric(18,2) not null check (amount > 0),
    value_date       date          not null,
    external_ref     varchar(60),
    idempotency_key  varchar(80)   not null unique,
    status           varchar(10)   not null check (status in ('SUCCESS','REVERSED')),
    collected_by     bigint,
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);
create unique index ux_lms_receipt_ext on lms_receipt (mode, external_ref) where external_ref is not null;

create table lms_receipt_allocation (
    id              bigint generated always as identity primary key,
    receipt_id      bigint        not null references lms_receipt (id),
    component       varchar(10)   not null,
    installment_no  int,
    bucket          varchar(10)   not null,
    amount          numeric(18,2) not null check (amount > 0)
);
