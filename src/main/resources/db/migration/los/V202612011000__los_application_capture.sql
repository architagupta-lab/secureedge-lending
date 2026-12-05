-- =====================================================================
-- LOS stage 1: application capture (Blueprint 8.2).
-- FKs only inside the los module; product/branch/customer/user are ID columns.
-- =====================================================================

create table los_application_counter (
    branch_code  varchar(20) not null,
    year         int         not null,
    last_no      bigint      not null,
    primary key (branch_code, year)
);

create table los_application (
    id                      bigint generated always as identity primary key,
    application_no          varchar(40)   not null unique,
    channel                 varchar(10)   not null check (channel in ('BRANCH','BC','ONLINE')),
    product_id              bigint        not null,
    product_code            varchar(30)   not null,
    branch_id               bigint        not null,
    sourced_by              bigint        not null,
    primary_customer_id     bigint        not null,
    primary_applicant_name  varchar(150)  not null,
    requested_amount        numeric(18,2) not null check (requested_amount > 0),
    tenure_months           int           not null check (tenure_months > 0),
    purpose                 varchar(30)   not null,
    status                  varchar(30)   not null,
    stage_entered_at        timestamptz   not null,
    application_date        date          not null,
    submitted_at            timestamptz,
    cancel_reason_code      varchar(30),
    created_at              timestamptz   not null default now(),
    created_by              bigint,
    updated_at              timestamptz,
    updated_by              bigint,
    version                 bigint        not null default 0
);
create index ix_los_application_queue on los_application (status, branch_id);
create index ix_los_application_dupe on los_application (primary_customer_id, product_code, status);
create index ix_los_application_sourced on los_application (sourced_by);
create index ix_los_application_date on los_application (application_date);

create table los_applicant (
    id                 bigint generated always as identity primary key,
    application_id     bigint       not null references los_application (id),
    customer_id        bigint       not null,
    role               varchar(20)  not null check (role in ('PRIMARY','CO_APPLICANT','GUARANTOR')),
    relationship       varchar(30),
    display_name       varchar(150) not null,
    income_considered  boolean      not null default true,
    created_at         timestamptz  not null default now(),
    created_by         bigint,
    updated_at         timestamptz,
    updated_by         bigint,
    version            bigint       not null default 0,
    unique (application_id, customer_id)
);
create unique index ux_los_applicant_one_primary on los_applicant (application_id) where role = 'PRIMARY';
create index ix_los_applicant_customer on los_applicant (customer_id);

create table los_employment_income (
    id              bigint generated always as identity primary key,
    applicant_id    bigint        not null unique references los_applicant (id) on delete cascade,
    type            varchar(20)   not null check (type in ('SALARIED','SELF_EMPLOYED','AGRI')),
    employer        varchar(150),
    monthly_income  numeric(18,2) not null check (monthly_income >= 0),
    created_at      timestamptz   not null default now(),
    created_by      bigint,
    updated_at      timestamptz,
    updated_by      bigint,
    version         bigint        not null default 0
);

create table los_status_history (
    id                      bigint generated always as identity primary key,
    application_id          bigint       not null references los_application (id),
    from_status             varchar(30),
    to_status               varchar(30)  not null,
    action                  varchar(40)  not null,
    user_id                 bigint,
    remarks                 varchar(500),
    stage_duration_seconds  bigint,
    at                      timestamptz  not null
);
create index ix_los_status_history_app on los_status_history (application_id, at);
