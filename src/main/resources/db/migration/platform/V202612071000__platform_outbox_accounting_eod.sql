-- Outbox (Blueprint 8.1 int_outbox), accounting (acc_gl_entry + GL code mapping), EOD control, holidays.
create table int_outbox (
    id               bigint generated always as identity primary key,
    aggregate_type   varchar(40)  not null,
    aggregate_id     bigint       not null,
    event_type       varchar(40)  not null,
    payload          varchar(2000) not null,
    status           varchar(10)  not null check (status in ('PENDING','DONE','FAILED')),
    attempts         int          not null default 0,
    next_attempt_at  timestamptz  not null,
    last_error       varchar(500),
    created_at       timestamptz  not null,
    done_at          timestamptz
);
create index ix_int_outbox_due on int_outbox (status, next_attempt_at) where status = 'PENDING';

create table acc_gl_code (
    logical_account  varchar(40) primary key,
    gl_code          varchar(20) not null,
    description      varchar(150) not null,
    active           boolean     not null default true
);
-- Dev mapping: replace gl_code values with the bank's chart of accounts before UAT.
insert into acc_gl_code values
 ('LOAN_PRINCIPAL',      '1401001', 'Loans and advances - principal outstanding', true),
 ('DISBURSAL_PAYABLE',   '2501001', 'Disbursal payable / borrower CASA credit', true),
 ('FEE_INCOME',          '4201001', 'Processing fee income', true),
 ('GST_PAYABLE',         '2601001', 'Output GST payable', true),
 ('INTEREST_RECEIVABLE', '1402001', 'Interest receivable on loans', true),
 ('INTEREST_INCOME',     '4101001', 'Interest income on loans', true),
 ('COLLECTION_CLEARING', '2502001', 'Collections clearing (NACH / UPI / branch)', true),
 ('EXCESS_PAYABLE',      '2503001', 'Excess received from borrowers', true),
 ('CHARGE_RECEIVABLE',   '1403001', 'Charges receivable', true),
 ('CHARGE_INCOME',       '4202001', 'Penal / bounce charge income', true);

create table acc_gl_entry (
    id               bigint generated always as identity primary key,
    txn_ref          varchar(60)   not null,
    gl_code          varchar(20)   not null,
    logical_account  varchar(40)   not null,
    branch_id        bigint        not null,
    dr_cr            varchar(2)    not null check (dr_cr in ('DR','CR')),
    amount           numeric(18,2) not null check (amount > 0),
    value_date       date          not null,
    posted_to_cbs    boolean       not null default false,
    cbs_ref          varchar(60),
    created_at       timestamptz   not null default now()
);
create index ix_acc_gl_entry_txn on acc_gl_entry (txn_ref);
create index ix_acc_gl_entry_unposted on acc_gl_entry (posted_to_cbs, value_date) where not posted_to_cbs;

create table bat_job_run (
    id             bigint generated always as identity primary key,
    job_name       varchar(60)  not null,
    business_date  date         not null,
    status         varchar(25)  not null,
    processed      int          not null default 0,
    failed         int          not null default 0,
    started_at     timestamptz  not null,
    ended_at       timestamptz
);
create unique index ux_bat_job_run on bat_job_run (job_name, business_date);

create table bat_job_error (
    id          bigint generated always as identity primary key,
    job_run_id  bigint       not null,
    item_id     bigint,
    message     varchar(500) not null,
    at          timestamptz  not null default now()
);

create table mst_holiday (
    id            bigint generated always as identity primary key,
    holiday_date  date         not null unique,
    description   varchar(150) not null,
    active        boolean      not null default true
);

insert into sec_permission (id, code, description) values (80, 'BATCH:EOD_RUN', 'Run end-of-day and view EOD status');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r, sec_permission p where r.code in ('ADMIN','OPERATIONS') and p.code = 'BATCH:EOD_RUN'
on conflict do nothing;
