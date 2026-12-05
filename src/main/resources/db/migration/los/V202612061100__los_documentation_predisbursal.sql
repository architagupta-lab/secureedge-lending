-- LOS stages 7-8 (Blueprint 8.2: los_kfs, los_mandate) + eSign transactions + condition clearing remarks.
create table los_kfs (
    id                      bigint generated always as identity primary key,
    application_id          bigint        not null references los_application (id),
    sanction_id             bigint        not null references los_sanction (id),
    kfs_doc_id              bigint        not null,
    sanction_letter_doc_id  bigint        not null,
    agreement_doc_id        bigint        not null,
    apr                     numeric(7,2)  not null,
    net_disbursed           numeric(18,2) not null,
    total_interest          numeric(18,2) not null,
    total_payable           numeric(18,2) not null,
    language                varchar(5)    not null,
    status                  varchar(12)   not null check (status in ('GENERATED','ACCEPTED','SUPERSEDED')),
    shown_at                timestamptz,
    otp_hash                varchar(64),
    otp_expires_at          timestamptz,
    otp_attempts            int           not null default 0,
    accepted_at             timestamptz,
    accept_ip               varchar(64),
    accept_device           varchar(255),
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);
create index ix_los_kfs_app on los_kfs (application_id, id desc);

create table los_esign (
    id                  bigint generated always as identity primary key,
    application_id      bigint       not null references los_application (id),
    kfs_id              bigint       not null references los_kfs (id),
    document_id         bigint       not null,
    txn_id              varchar(60)  not null unique,
    status              varchar(10)  not null check (status in ('INITIATED','SIGNED','FAILED','EXPIRED')),
    expires_at          timestamptz  not null,
    signed_document_id  bigint,
    completed_at        timestamptz,
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);

create table los_mandate (
    id              bigint generated always as identity primary key,
    application_id  bigint        not null references los_application (id),
    type            varchar(15)   not null check (type in ('ENACH','UPI_AUTOPAY','PHYSICAL_NACH','SI')),
    umrn            varchar(40),
    bank_account    varchar(200)  not null,     -- encrypted
    ifsc            varchar(11)   not null,
    max_amount      numeric(18,2) not null,
    status          varchar(10)   not null check (status in ('ACTIVE','PENDING','REJECTED','CANCELLED')),
    message         varchar(300),
    int_log_id      bigint,
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);
create unique index ux_los_mandate_umrn on los_mandate (umrn) where umrn is not null;

alter table los_sanction_condition add column clear_remarks varchar(500);
