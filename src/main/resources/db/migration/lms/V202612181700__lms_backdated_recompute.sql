-- Task 35: backdated transactions recompute DPD / accrual / classification / penal charges.
create table lms_recompute_run (
    id               bigint generated always as identity primary key,
    loan_account_id  bigint       not null references lms_loan_account (id),
    from_date        date         not null,
    business_date    date         not null,
    trigger_type     varchar(20)  not null check (trigger_type in ('RECEIPT', 'RECEIPT_REVERSAL', 'MANUAL')),
    trigger_ref      varchar(60),
    status           varchar(12)  not null check (status in ('DONE', 'UNSUPPORTED')),
    reason           varchar(300),
    summary          jsonb        not null default '{}'::jsonb,
    requested_by     bigint,
    created_at       timestamptz  not null default now()
);
create index ix_lms_recompute_run_loan on lms_recompute_run (loan_account_id, id desc);

insert into sec_permission (id, code, description) values
 (146, 'LMS_RECOMPUTE:RUN', 'Run a backdated recompute (DPD, accrual, penal charges, classification) on a loan'),
 (147, 'LMS_RECOMPUTE:VIEW', 'View backdated recompute runs');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('OPERATIONS','LMS_RECOMPUTE:RUN'), ('ACCOUNTS','LMS_RECOMPUTE:RUN'),
  ('OPERATIONS','LMS_RECOMPUTE:VIEW'), ('ACCOUNTS','LMS_RECOMPUTE:VIEW'), ('BRANCH_OFFICER','LMS_RECOMPUTE:VIEW')
) on conflict do nothing;
