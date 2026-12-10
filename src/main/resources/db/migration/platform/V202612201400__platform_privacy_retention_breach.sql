-- DPDP part 2: retention / erasure, personal data breach register, log retention.

-- ---------------------------------------------------------------- erasure
alter table doc_document drop constraint if exists doc_document_status_check;
alter table doc_document add constraint doc_document_status_check
    check (status in ('UPLOADED','VERIFIED','REJECTED','ERASED'));

-- One row per erased customer (the record that erasure happened, and why).
create table prv_erasure (
    id          bigint generated always as identity primary key,
    customer_id bigint        not null unique,
    trigger     varchar(10)   not null check (trigger in ('JOB','REQUEST')),
    request_id  bigint        references prv_request (id),
    erased_at   timestamptz   not null,
    erased_by   bigint,
    detail      varchar(1000) not null
);

-- ---------------------------------------------------------------- breach register
create table prv_breach (
    id                    bigint generated always as identity primary key,
    breach_no             varchar(30)   not null unique,
    title                 varchar(200)  not null,
    description           varchar(4000) not null,
    nature                varchar(30)   not null check (nature in ('UNAUTHORISED_ACCESS','DISCLOSURE','LOSS','ALTERATION',
                                                                   'DESTRUCTION','UNAVAILABILITY','OTHER')),
    data_categories       varchar(500)  not null,
    location              varchar(300),
    occurred_from         timestamptz,
    occurred_to           timestamptz,
    discovered_at         timestamptz   not null,
    report_due_at         timestamptz   not null,          -- discovered + 72 h (detailed report to the Board)
    estimated_affected    int,
    likely_impact         varchar(2000),
    mitigation            varchar(4000),
    contact_person        varchar(300)  not null,
    status                varchar(20)   not null check (status in ('OPEN','BOARD_INTIMATED','REPORTED','CLOSED')),
    board_intimated_at    timestamptz,
    board_intimation_ref  varchar(100),
    board_report_doc_id   bigint,
    board_reported_at     timestamptz,
    board_report_ref      varchar(100),
    customers_notified_at timestamptz,
    customers_notified    int           not null default 0,
    customers_to_contact  int           not null default 0,
    created_by            bigint,
    created_at            timestamptz   not null default now(),
    closed_by             bigint,
    closed_at             timestamptz,
    closure_notes         varchar(2000)
);
create index ix_prv_breach_open on prv_breach (report_due_at) where status in ('OPEN','BOARD_INTIMATED');
create sequence prv_breach_seq;

create table prv_breach_customer (
    breach_id    bigint      not null references prv_breach (id),
    customer_id  bigint      not null,
    notified_at  timestamptz,
    channel      varchar(10),
    primary key (breach_id, customer_id)
);
create index ix_prv_breach_customer_customer on prv_breach_customer (customer_id);

insert into mst_lookup (type, code, description, sort_order) values
 ('DOCUMENT_TYPE', 'BREACH_REPORT', 'Personal data breach report for the Data Protection Board (system generated)', 61)
on conflict do nothing;

insert into sec_permission (id, code, description) values
 (305, 'PRIVACY:BREACH', 'Record and handle personal data breaches (Board intimation, report, customer notice)'),
 (306, 'PRIVACY:ERASE',  'Erase a customer''s personal data after retention (DPDP erasure request)');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('ADMIN','PRIVACY:BREACH'), ('OPERATIONS','PRIVACY:BREACH'),
  ('ADMIN','PRIVACY:ERASE'), ('OPERATIONS','PRIVACY:ERASE')
) on conflict do nothing;

-- ---------------------------------------------------------------- log retention (DPDP Rules: logs kept at least one year)
create or replace function prv_keep_logs_one_year() returns trigger language plpgsql as $$
begin
    if old.at > now() - interval '365 days' then
        raise exception 'Integration logs are kept for at least one year (DPDP Rules); row % is too recent to delete', old.id;
    end if;
    return old;
end
$$;
create trigger trg_int_api_log_keep_one_year before delete on int_api_log
    for each row execute function prv_keep_logs_one_year();
