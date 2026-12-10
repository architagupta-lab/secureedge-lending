-- Charge waiver with maker-checker (Blueprint 5.1, 8.3 lms_waiver, 9.3 /charges /waivers /waivers/{wid}/decision).
-- A waiver reduces what the borrower owes on one levied charge; it never touches principal or interest.

alter table lms_charge add column waived numeric(18,2) not null default 0 check (waived >= 0);
alter table lms_charge add constraint lms_charge_paid_waived_check check (paid + waived <= amount + gst);

create table lms_waiver (
    id                bigint generated always as identity primary key,
    loan_account_id   bigint        not null references lms_loan_account (id),
    charge_id         bigint        not null references lms_charge (id),
    component         varchar(10)   not null default 'CHARGE' check (component in ('CHARGE')),
    amount            numeric(18,2) not null check (amount > 0),
    gst_part          numeric(18,2) not null default 0 check (gst_part >= 0),
    reason            varchar(500)  not null,
    status            varchar(10)   not null check (status in ('REQUESTED','APPROVED','REJECTED')),
    requested_by      bigint        not null,
    requested_at      timestamptz   not null,
    decided_by        bigint,
    decided_at        timestamptz,
    decision_remarks  varchar(500),
    value_date        date
);
create index ix_lms_waiver_loan on lms_waiver (loan_account_id, status);
-- one open request per charge
create unique index ux_lms_waiver_open_charge on lms_waiver (charge_id) where status = 'REQUESTED';

insert into sec_permission (id, code, description) values
 (133, 'LMS_WAIVER:REQUEST', 'Request a charge waiver (maker)'),
 (134, 'LMS_WAIVER:APPROVE', 'Approve or reject a charge waiver (checker)');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('OPERATIONS','LMS_WAIVER:REQUEST'), ('BRANCH_OFFICER','LMS_WAIVER:REQUEST'), ('COLLECTION_MANAGER','LMS_WAIVER:REQUEST'),
  ('ACCOUNTS','LMS_WAIVER:APPROVE'), ('SANCTIONING_AUTHORITY','LMS_WAIVER:APPROVE')
) on conflict do nothing;
