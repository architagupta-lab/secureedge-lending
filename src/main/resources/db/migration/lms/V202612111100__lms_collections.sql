-- Collections (Blueprint 5.1.4, 8.3 collection tables, 16.5 guardrails).
create table cfg_collection_strategy (
    bucket                 varchar(10) primary key,
    from_dpd               int         not null,
    to_dpd                 int         not null,
    channel                varchar(10) not null check (channel in ('TELE','FIELD','LEGAL')),
    reminder_template      varchar(40),
    max_contacts_per_day   int         not null,
    active                 boolean     not null default true
);
-- Dev strategy (bank to confirm): reminders weekly while overdue; at most 3 call / visit contacts a day.
insert into cfg_collection_strategy values
 ('1-30',  1,  30,     'TELE',  'COLLECTION_REMINDER', 3, true),
 ('31-60', 31, 60,     'FIELD', 'COLLECTION_REMINDER', 3, true),
 ('61-90', 61, 90,     'FIELD', 'COLLECTION_REMINDER', 2, true),
 ('90+',   91, 100000, 'LEGAL', null,                  2, true);

create table lms_collection_case (
    id                 bigint generated always as identity primary key,
    loan_account_id    bigint      not null references lms_loan_account (id),
    opened_on          date        not null,
    status             varchar(10) not null check (status in ('OPEN','CLOSED')),
    bucket             varchar(10) not null,
    channel            varchar(10) not null,
    assigned_agent     bigint,
    assigned_on        date,
    reminder_pending   boolean     not null default false,
    last_reminder_on   date,
    closed_on          date,
    close_reason       varchar(15)
);
create unique index ux_lms_collection_case_open on lms_collection_case (loan_account_id) where status = 'OPEN';
create index ix_lms_collection_case_agent on lms_collection_case (assigned_agent, status);

create table lms_collection_activity (
    id          bigint generated always as identity primary key,
    case_id     bigint        not null references lms_collection_case (id),
    agent_id    bigint,
    type        varchar(15)   not null,
    outcome     varchar(40),
    remarks     varchar(500),
    ptp_date    date,
    ptp_amount  numeric(18,2),
    ptp_status  varchar(10) check (ptp_status in ('OPEN','KEPT','BROKEN')),
    at          timestamptz   not null
);
create index ix_lms_collection_activity_case on lms_collection_activity (case_id);

insert into sec_permission (id, code, description) values
 (101, 'LMS_COLLECTION:WORK',   'Work allocated collection cases'),
 (102, 'LMS_COLLECTION:MANAGE', 'Monitor and reassign collection cases');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('COLLECTION_AGENT','LMS_COLLECTION:WORK'), ('COLLECTION_MANAGER','LMS_COLLECTION:MANAGE'), ('OPERATIONS','LMS_COLLECTION:MANAGE')
) on conflict do nothing;
-- Blueprint 3.10: a collection agent sees allocated cases only - not every loan in the branch.
delete from sec_role_permission
where role_id = (select id from sec_role where code = 'COLLECTION_AGENT')
  and permission_id = (select id from sec_permission where code = 'LMS_LOAN:VIEW');
