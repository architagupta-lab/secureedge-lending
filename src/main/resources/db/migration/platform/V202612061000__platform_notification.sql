-- ntf_notification (Blueprint 8.1). Recipient masked; OTPs and sensitive params never stored.
create table ntf_notification (
    id             bigint generated always as identity primary key,
    channel        varchar(10)   not null check (channel in ('SMS','EMAIL','WHATSAPP','PUSH')),
    template_code  varchar(40)   not null,
    recipient      varchar(100)  not null,
    payload        varchar(2000) not null,
    status         varchar(10)   not null check (status in ('SENT','FAILED','PENDING')),
    provider_ref   varchar(60),
    reference_id   varchar(80),
    sent_at        timestamptz
);
create index ix_ntf_notification_ref on ntf_notification (reference_id);
