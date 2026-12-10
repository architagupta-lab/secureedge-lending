-- Due-date change with maker-checker (Blueprint 5.1.6 DUE_DATE_CHANGE, 9.3 servicing requests).
-- The next unraised instalment moves to the new EMI day; EMI and instalment count stay; interest for the days moved
-- is added to (or, when the date moves earlier, taken off) that first instalment.

create table lms_due_date_change (
    id                     bigint generated always as identity primary key,
    loan_account_id        bigint        not null references lms_loan_account (id),
    old_emi_day            int           not null,
    new_emi_day            int           not null check (new_emi_day between 1 and 28),
    old_next_due           date          not null,
    new_next_due           date          not null,
    shift_days             int           not null,
    principal              numeric(18,2) not null,
    interest_adjustment    numeric(18,2) not null,
    first_instalment       numeric(18,2) not null,
    old_maturity           date,
    new_maturity           date,
    reason                 varchar(500)  not null,
    status                 varchar(10)   not null check (status in ('REQUESTED','APPROVED','REJECTED')),
    requested_by           bigint        not null,
    requested_at           timestamptz   not null,
    decided_by             bigint,
    decided_at             timestamptz,
    decision_remarks       varchar(500)
);
create index ix_lms_due_date_change_loan on lms_due_date_change (loan_account_id, status);
create unique index ux_lms_due_date_change_open on lms_due_date_change (loan_account_id) where status = 'REQUESTED';

insert into sec_permission (id, code, description) values
 (135, 'LMS_DUE_DATE:REQUEST', 'Request an EMI due-date change (maker)'),
 (136, 'LMS_DUE_DATE:APPROVE', 'Approve or reject an EMI due-date change (checker)');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('OPERATIONS','LMS_DUE_DATE:REQUEST'), ('BRANCH_OFFICER','LMS_DUE_DATE:REQUEST'),
  ('SANCTIONING_AUTHORITY','LMS_DUE_DATE:APPROVE')
) on conflict do nothing;
