-- Reporting (Blueprint 13.2): async report requests + daily loan snapshot for MIS.
create table rpt_report_request (
    id            bigint generated always as identity primary key,
    report_code   varchar(40)  not null,
    params        jsonb        not null,
    status        varchar(10)  not null check (status in ('QUEUED','RUNNING','READY','FAILED')),
    requested_by  bigint       not null,
    requested_at  timestamptz  not null,
    finished_at   timestamptz,
    document_id   bigint,
    row_count     int,
    summary       jsonb,
    error         varchar(500)
);
create index ix_rpt_report_request_user on rpt_report_request (requested_by, id desc);

create table rpt_loan_snapshot (
    business_date          date          not null,
    loan_account_id        bigint        not null,
    loan_no                varchar(40)   not null,
    branch_id              bigint        not null,
    product_code           varchar(30)   not null,
    status                 varchar(25)   not null,
    asset_class            varchar(15)   not null,
    npa_date               date,
    dpd                    int           not null,
    bucket                 varchar(10)   not null,
    principal_outstanding  numeric(18,2) not null,
    interest_due           numeric(18,2) not null,
    charges_due            numeric(18,2) not null,
    overdue                numeric(18,2) not null,
    provision              numeric(18,2) not null,
    primary key (business_date, loan_account_id)
);

insert into sec_permission (id, code, description) values
 (110, 'REPORT:MIS',        'Run MIS reports'),
 (111, 'REPORT:REGULATORY', 'Run regulatory reports and the CIC bureau file (contain customer data)');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('ADMIN','REPORT:MIS'), ('AUDITOR','REPORT:MIS'), ('ACCOUNTS','REPORT:MIS'), ('OPERATIONS','REPORT:MIS'),
  ('SANCTIONING_AUTHORITY','REPORT:MIS'), ('COLLECTION_MANAGER','REPORT:MIS'), ('CREDIT_ANALYST','REPORT:MIS'),
  ('ACCOUNTS','REPORT:REGULATORY'), ('ADMIN','REPORT:REGULATORY')
) on conflict do nothing;

alter table lms_collection_activity add column amount numeric(18,2);
