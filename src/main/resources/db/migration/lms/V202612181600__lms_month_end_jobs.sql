-- Month-end jobs (task 33; Blueprint 10.3, 13.1b): accrual GL with auto-reversal, and regulatory returns.

-- 1. Month-end accrual GL. Interest accrued since the last due date but not yet due is booked to income at month-end and
--    reversed on the first EOD of the next month (the EMI-due posting then recognises the whole instalment interest, so
--    nothing is counted twice). One row per loan and month-end: it makes the job idempotent and is the audit of what was booked.
create table lms_accrual_gl (
    id               bigint generated always as identity primary key,
    loan_account_id  bigint        not null references lms_loan_account (id),
    branch_id        bigint        not null,
    as_of            date          not null,
    amount           numeric(18,2) not null check (amount > 0),
    txn_ref          varchar(60)   not null,
    posted_on        date          not null,
    reversed_on      date,
    reversal_ref     varchar(60),
    unique (loan_account_id, as_of)
);
create index ix_lms_accrual_gl_open on lms_accrual_gl (as_of) where reversed_on is null;

-- Logical account for interest accrued but not yet due. Dev mapping: replace the GL code with the bank's chart of accounts.
insert into acc_gl_code (logical_account, gl_code, description, active) values
 ('INTEREST_ACCRUED', '1404001', 'Interest accrued but not due on loans', true);

-- 2. Regulatory returns. Each return is an existing report generated for the month-end by the month-end job. The bank's
--    formats (XBRL / CIMS) are not available yet, so a return is the report's CSV; a format adapter can replace it later
--    without changing the schedule or the run history.
create table cfg_regulatory_return (
    id           bigint generated always as identity primary key,
    code         varchar(30)  not null unique,
    title        varchar(150) not null,
    report_code  varchar(40)  not null,
    param_style  varchar(10)  not null check (param_style in ('AS_OF', 'PERIOD')),
    active       boolean      not null default true
);
-- AS_OF: report takes asOf = the month-end. PERIOD: report takes from = first day of the month, to = the month-end.
insert into cfg_regulatory_return (code, title, report_code, param_style) values
 ('CRILC_SMA',    'CRILC / SMA large-exposure data',          'CRILC_SMA',    'AS_OF'),
 ('PROVISIONING', 'Provisioning statement',                   'PROVISIONING', 'AS_OF'),
 ('NPA_MOVEMENT', 'NPA movement (monthly)',                   'NPA_MOVEMENT', 'PERIOD'),
 ('PORTFOLIO',    'Portfolio outstanding by product / branch', 'PORTFOLIO',    'AS_OF');

create table rpt_regulatory_return_run (
    id           bigint generated always as identity primary key,
    return_id    bigint      not null references cfg_regulatory_return (id),
    as_of        date        not null,
    request_id   bigint      not null references rpt_report_request (id),
    created_at   timestamptz not null default now(),
    unique (return_id, as_of)
);
