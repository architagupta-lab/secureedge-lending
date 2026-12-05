-- Phase 6 hardening: EOD day lock (Blueprint 13.1 #1), window-bound SMS queue (#11, 16.5), stale-draft reason (#9).
alter table bat_business_date drop constraint if exists bat_business_date_status_check;
alter table bat_business_date add constraint bat_business_date_status_check check (status in ('OPEN', 'EOD', 'CLOSED'));
-- exactly one current (OPEN or EOD) business date
create unique index if not exists ux_bat_business_date_current on bat_business_date ((true)) where status in ('OPEN', 'EOD');

create table ntf_sms_queue (
    id              bigint generated always as identity primary key,
    mobile_enc      varchar(200) not null,
    template_code   varchar(40)  not null,
    params          jsonb        not null,
    sensitive_keys  varchar(200),
    reference_id    varchar(120) not null unique,
    status          varchar(10)  not null check (status in ('QUEUED','SENT','FAILED')),
    attempts        int          not null default 0,
    last_error      varchar(200),
    queued_at       timestamptz  not null,
    sent_at         timestamptz
);
create index ix_ntf_sms_queue_pending on ntf_sms_queue (id) where status = 'QUEUED';

insert into mst_reason_code (type, code, description, sort_order) values
 ('CANCELLATION', 'STALE_DRAFT', 'Draft not submitted in time (system)', 90)
on conflict do nothing;
