-- =====================================================================
-- Platform base schema (Blueprint 8.1). Prefixes: bat_ mst_ sec_ cus_ cfg_ aud_
-- Money NUMERIC(18,2), rates NUMERIC(9,6). Cross-module references are
-- plain indexed ID columns, never foreign keys (Blueprint 8.4).
-- =====================================================================

-- ---------- batch: business date ------------------------------------
create table bat_business_date (
    id             bigint generated always as identity primary key,
    business_date  date        not null unique,
    status         varchar(10) not null check (status in ('OPEN', 'CLOSED')),
    opened_at      timestamptz not null default now(),
    closed_at      timestamptz
);
create unique index ux_bat_business_date_open on bat_business_date (status) where status = 'OPEN';

-- ---------- masters --------------------------------------------------
create table mst_branch (
    id          bigint generated always as identity primary key,
    code        varchar(20)  not null unique,
    name        varchar(150) not null,
    ifsc        varchar(11),
    type        varchar(10)  not null check (type in ('BRANCH', 'RO', 'HO')),
    parent_id   bigint references mst_branch (id),
    active      boolean      not null default true,
    created_at  timestamptz  not null default now(),
    created_by  bigint,
    updated_at  timestamptz,
    updated_by  bigint,
    version     bigint       not null default 0
);
create index ix_mst_branch_parent on mst_branch (parent_id);

create table mst_reason_code (
    id          bigint generated always as identity primary key,
    type        varchar(30)  not null,
    code        varchar(30)  not null,
    description varchar(250) not null,
    sort_order  int          not null default 0,
    active      boolean      not null default true,
    created_at  timestamptz  not null default now(),
    created_by  bigint,
    updated_at  timestamptz,
    updated_by  bigint,
    version     bigint       not null default 0,
    unique (type, code)
);

create table mst_lookup (
    id          bigint generated always as identity primary key,
    type        varchar(30)  not null,
    code        varchar(30)  not null,
    description varchar(250) not null,
    sort_order  int          not null default 0,
    active      boolean      not null default true,
    created_at  timestamptz  not null default now(),
    created_by  bigint,
    updated_at  timestamptz,
    updated_by  bigint,
    version     bigint       not null default 0,
    unique (type, code)
);

-- ---------- security / users ----------------------------------------
create table sec_permission (
    id          bigint       primary key,
    code        varchar(60)  not null unique,
    description varchar(250)
);

create table sec_role (
    id    bigint       primary key,
    code  varchar(40)  not null unique,
    name  varchar(100) not null
);

create table sec_role_permission (
    role_id        bigint not null references sec_role (id),
    permission_id  bigint not null references sec_permission (id),
    primary key (role_id, permission_id)
);

create table sec_user (
    id                    bigint generated always as identity primary key,
    username              varchar(50)  not null,
    full_name             varchar(150) not null,
    mobile                varchar(15),
    email                 varchar(150),
    branch_id             bigint       not null,   -- -> mst_branch (other module: no FK)
    status                varchar(10)  not null check (status in ('ACTIVE', 'INACTIVE')),
    password_hash         varchar(100) not null,
    password_changed_at   timestamptz,
    must_change_password  boolean      not null default true,
    failed_attempts       int          not null default 0,
    locked_until          timestamptz,
    last_login_at         timestamptz,
    created_at            timestamptz  not null default now(),
    created_by            bigint,
    updated_at            timestamptz,
    updated_by            bigint,
    version               bigint       not null default 0
);
create unique index ux_sec_user_username on sec_user (lower(username));
create index ix_sec_user_branch on sec_user (branch_id);

create table sec_user_role (
    user_id  bigint not null references sec_user (id),
    role_id  bigint not null references sec_role (id),
    primary key (user_id, role_id)
);

create table sec_password_history (
    id             bigint generated always as identity primary key,
    user_id        bigint       not null references sec_user (id),
    password_hash  varchar(100) not null,
    changed_at     timestamptz  not null
);
create index ix_sec_password_history_user on sec_password_history (user_id, changed_at desc);

create table sec_refresh_token (
    id          bigint generated always as identity primary key,
    user_id     bigint      not null,
    token_hash  varchar(64) not null unique,
    issued_at   timestamptz not null,
    expires_at  timestamptz not null,
    revoked_at  timestamptz
);
create index ix_sec_refresh_token_user on sec_refresh_token (user_id) where revoked_at is null;

-- ---------- product configuration -----------------------------------
create table cfg_loan_product (
    id                 bigint generated always as identity primary key,
    code               varchar(30)   not null,
    name               varchar(150)  not null,
    category           varchar(20)   not null check (category in ('PERSONAL','HOME','GOLD','KCC','MSME','VEHICLE')),
    secured            boolean       not null,
    min_amount         numeric(18,2) not null,
    max_amount         numeric(18,2) not null,
    min_tenure_months  int           not null,
    max_tenure_months  int           not null,
    interest_type      varchar(10)   not null check (interest_type in ('FIXED','FLOATING')),
    interest_method    varchar(10)   not null check (interest_method in ('REDUCING','FLAT')),
    benchmark          varchar(30),
    spread             numeric(9,6),
    card_rate          numeric(9,6)  not null,
    emi_rounding       varchar(20)   not null default 'NEAREST_RUPEE',
    effective_from     date          not null,
    effective_to       date,
    active             boolean       not null default true,
    created_at         timestamptz   not null default now(),
    created_by         bigint,
    updated_at         timestamptz,
    updated_by         bigint,
    version            bigint        not null default 0,
    unique (code, effective_from),
    check (min_amount <= max_amount),
    check (min_tenure_months <= max_tenure_months)
);

-- ---------- customer master -----------------------------------------
create sequence cus_cif_seq start 1;

create table cus_customer (
    id           bigint generated always as identity primary key,
    cif_no       varchar(20)  not null unique,
    type         varchar(20)  not null check (type in ('INDIVIDUAL','NON_INDIVIDUAL')),
    name         varchar(150) not null,
    dob          date,
    pan          varchar(200),            -- AES-256-GCM ciphertext (Base64)
    pan_hash     varchar(64),             -- HMAC-SHA256 for exact search
    mobile       varchar(200),            -- ciphertext
    mobile_hash  varchar(64),
    email        varchar(150),
    ckyc_no      varchar(30),
    cbs_cif      varchar(30),
    created_at   timestamptz  not null default now(),
    created_by   bigint,
    updated_at   timestamptz,
    updated_by   bigint,
    version      bigint       not null default 0
);
create unique index ux_cus_customer_pan_hash on cus_customer (pan_hash) where pan_hash is not null;
create index ix_cus_customer_mobile_hash on cus_customer (mobile_hash);

-- ---------- audit (append-only) -------------------------------------
create sequence aud_audit_log_seq increment 50;
create table aud_audit_log (
    id           bigint       primary key,
    entity_type  varchar(50)  not null,
    entity_id    bigint,
    action       varchar(50)  not null,
    old_value    jsonb,
    new_value    jsonb,
    user_id      bigint,
    username     varchar(50),
    ip           varchar(64),
    device       varchar(255),
    trace_id     varchar(64),
    at           timestamptz  not null
);
create index ix_aud_audit_log_entity on aud_audit_log (entity_type, entity_id, at desc);
create index ix_aud_audit_log_user on aud_audit_log (user_id, at desc);

create sequence aud_login_log_seq increment 50;
create table aud_login_log (
    id        bigint       primary key,
    user_id   bigint,
    username  varchar(50),
    event     varchar(20)  not null,
    detail    varchar(100),
    ip        varchar(64),
    device    varchar(255),
    at        timestamptz  not null
);
create index ix_aud_login_log_user on aud_login_log (user_id, at desc);

-- ---------- Spring Modulith event publication registry ---------------
-- Guarantees @ApplicationModuleListener events are delivered after commit (retried on restart).
create table event_publication (
    id                uuid         primary key,
    listener_id       varchar(512) not null,
    event_type        varchar(512) not null,
    serialized_event  text         not null,
    publication_date  timestamptz  not null,
    completion_date   timestamptz
);
create index ix_event_publication_incomplete on event_publication (completion_date) where completion_date is null;
