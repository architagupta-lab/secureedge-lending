-- LOS stage 2: KYC (Blueprint 8.2 los_kyc_verification) + configurable requirements + rejection reason.
create table los_kyc_verification (
    id                bigint generated always as identity primary key,
    application_id    bigint       not null references los_application (id),
    applicant_id      bigint       not null references los_applicant (id),
    check_type        varchar(20)  not null check (check_type in ('PAN','UPI_NAME','PENNY_DROP','IFSC')),
    provider_status   varchar(20)  not null,
    outcome           varchar(10)  not null check (outcome in ('PASSED','REVIEW','FAILED')),
    match_score       int,
    name_returned     varchar(200),
    message           varchar(300),
    account_number    varchar(200),            -- AES-256-GCM ciphertext (PENNY_DROP only)
    ifsc              varchar(11),
    vendor_ref        varchar(60),
    int_log_id        bigint,                  -- -> int_api_log (other module: no FK)
    run_by            bigint,                  -- null = system (automatic check)
    decision          varchar(10) check (decision in ('ACCEPTED','REJECTED')),
    decided_by        bigint,
    decided_at        timestamptz,
    decision_remarks  varchar(500),
    created_at        timestamptz  not null default now(),
    created_by        bigint,
    updated_at        timestamptz,
    updated_by        bigint,
    version           bigint       not null default 0
);
create index ix_los_kyc_verification_app on los_kyc_verification (application_id, applicant_id, check_type, id desc);

create table cfg_kyc_requirement (
    id              bigint       primary key,
    product_code    varchar(30),                -- null = default for all products
    applicant_role  varchar(20)  not null check (applicant_role in ('PRIMARY','CO_APPLICANT','GUARANTOR')),
    check_type      varchar(20)  not null,
    active          boolean      not null default true,
    unique (product_code, applicant_role, check_type)
);
insert into cfg_kyc_requirement (id, product_code, applicant_role, check_type) values
 (1, null, 'PRIMARY',      'PAN'),
 (2, null, 'PRIMARY',      'PENNY_DROP'),
 (3, null, 'CO_APPLICANT', 'PAN'),
 (4, null, 'GUARANTOR',    'PAN');

alter table los_application add column rejection_reason_code varchar(30);
