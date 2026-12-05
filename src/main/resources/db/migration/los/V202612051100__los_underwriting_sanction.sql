-- LOS stages 5-6 (Blueprint 8.2): policy results, deviations, appraisal note, queries, sanction, conditions.
create table los_policy_result (
    id               bigint generated always as identity primary key,
    application_id   bigint       not null references los_application (id),
    run_no           int          not null,
    rule_code        varchar(40)  not null,
    rule_version     int          not null,
    description      varchar(200) not null,
    expression       varchar(500) not null,
    severity         varchar(12)  not null,
    deviation_level  int,
    result           varchar(5)   not null check (result in ('PASS','FAIL','ERROR')),
    actual_value     varchar(500),
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);
create index ix_los_policy_result_app on los_policy_result (application_id, run_no);

create table los_deviation (
    id                bigint generated always as identity primary key,
    application_id    bigint       not null references los_application (id),
    run_no            int          not null,
    rule_code         varchar(40)  not null,
    level             int          not null check (level between 1 and 3),
    description       varchar(200) not null,
    actual_value      varchar(500),
    justification     varchar(1000),
    status            varchar(12)  not null check (status in ('PENDING','APPROVED','REJECTED','SUPERSEDED')),
    decided_by        bigint,
    decided_at        timestamptz,
    decision_remarks  varchar(500),
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);
create index ix_los_deviation_app on los_deviation (application_id, status);

create table los_appraisal_note (
    id                   bigint generated always as identity primary key,
    application_id       bigint        not null references los_application (id),
    analyst_id           bigint        not null,
    recommendation       varchar(10)   not null check (recommendation in ('APPROVE','REJECT')),
    recommended_amount   numeric(18,2) not null,
    recommended_tenure   int           not null,
    notes                varchar(4000) not null,
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);
create index ix_los_appraisal_note_app on los_appraisal_note (application_id, id desc);

create table los_query (
    id                 bigint generated always as identity primary key,
    application_id     bigint        not null references los_application (id),
    raised_by          bigint        not null,
    query_text         varchar(1000) not null,
    raised_at          timestamptz   not null,
    response           varchar(1000),
    resolved_by        bigint,
    resolved_at        timestamptz,
    resolution_target  varchar(20),
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);
create index ix_los_query_app on los_query (application_id, id desc);

create table los_sanction (
    id                   bigint generated always as identity primary key,
    application_id       bigint        not null references los_application (id),
    sanction_no          varchar(40)   not null unique,
    amount               numeric(18,2) not null check (amount > 0),
    roi                  numeric(9,6)  not null,
    tenure_months        int           not null,
    emi                  numeric(18,2) not null,
    processing_fee       numeric(18,2) not null,
    fee_gst              numeric(18,2) not null,
    max_deviation_level  int           not null,
    valid_till           date          not null,
    status               varchar(12)   not null check (status in ('ACTIVE','SUPERSEDED','EXPIRED','ACCEPTED')),
    sanctioned_by        bigint        not null,
    supersedes_id        bigint references los_sanction (id),
    remarks              varchar(500),
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);
create unique index ux_los_sanction_active on los_sanction (application_id) where status = 'ACTIVE';

create table los_sanction_condition (
    id              bigint generated always as identity primary key,
    sanction_id     bigint        not null references los_sanction (id),
    condition_text  varchar(500)  not null,
    type            varchar(15)   not null check (type in ('PRE_DISBURSAL','POST_DISBURSAL')),
    status          varchar(10)   not null check (status in ('OPEN','CLEARED','WAIVED')),
    cleared_by      bigint,
    cleared_at      timestamptz,
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);
