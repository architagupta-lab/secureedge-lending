-- LOS stage 4: credit assessment (Blueprint 8.2).
create table los_consent (
    id            bigint generated always as identity primary key,
    application_id bigint      not null references los_application (id),
    applicant_id  bigint       not null references los_applicant (id),
    purpose       varchar(30)  not null check (purpose in ('BUREAU_PULL')),
    mode          varchar(20)  not null check (mode in ('OTP','SIGNED_FORM','DIGITAL')),
    reference     varchar(100),
    captured_by   bigint,
    captured_at   timestamptz  not null,
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);
create index ix_los_consent_app on los_consent (application_id, applicant_id);

create table los_bureau_report (
    id                  bigint generated always as identity primary key,
    application_id      bigint       not null references los_application (id),
    applicant_id        bigint       not null references los_applicant (id),
    customer_id         bigint       not null,
    bureau              varchar(20)  not null,
    outcome             varchar(10)  not null check (outcome in ('HIT','NO_HIT','ERROR')),
    score               int,
    pulled_on           date         not null,
    valid_till          date,
    report_storage_key  varchar(100),               -- encrypted raw report (DocumentStoragePort)
    summary             jsonb,
    reused_from_id      bigint references los_bureau_report (id),
    vendor_ref          varchar(60),
    int_log_id          bigint,
    message             varchar(300),
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);
create index ix_los_bureau_report_customer on los_bureau_report (customer_id, outcome, valid_till);
create index ix_los_bureau_report_app on los_bureau_report (application_id, applicant_id, id desc);

create table los_existing_obligation (
    id                bigint generated always as identity primary key,
    application_id    bigint        not null references los_application (id),
    applicant_id      bigint        not null references los_applicant (id),
    bureau_report_id  bigint        references los_bureau_report (id),
    lender            varchar(100)  not null,
    loan_type         varchar(40)   not null,
    emi               numeric(18,2) not null,
    outstanding       numeric(18,2) not null,
    source            varchar(10)   not null check (source in ('BUREAU','DECLARED')),
    considered        boolean       not null default true,
    exclusion_reason  varchar(300),
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);
create index ix_los_existing_obligation_app on los_existing_obligation (application_id);

create table los_collateral (
    id              bigint generated always as identity primary key,
    application_id  bigint        not null references los_application (id),
    type            varchar(10)   not null check (type in ('PROPERTY','GOLD','VEHICLE','FD')),
    description     varchar(300)  not null,
    market_value    numeric(18,2) not null check (market_value > 0),
    valuation_date  date          not null,
    valuer          varchar(150)  not null,
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);
create index ix_los_collateral_app on los_collateral (application_id);

create table los_eligibility (
    id               bigint generated always as identity primary key,
    application_id   bigint        not null references los_application (id),
    net_income       numeric(18,2) not null,
    existing_emis    numeric(18,2) not null,
    rate             numeric(9,6)  not null,
    foir             numeric(7,4)  not null,
    ltv              numeric(7,4),
    dscr             numeric(7,4),
    eligible_amount  numeric(18,2) not null,
    computed_emi     numeric(18,2) not null,
    limited_by       varchar(15)   not null,
    business_date    date          not null,
    calc_snapshot    jsonb         not null,
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);
create index ix_los_eligibility_app on los_eligibility (application_id, id desc);

create table los_score_result (
    id                 bigint generated always as identity primary key,
    application_id     bigint       not null references los_application (id),
    eligibility_id     bigint       not null references los_eligibility (id),
    scorecard_code     varchar(30)  not null,
    scorecard_version  int          not null,
    total_score        numeric(5,2) not null,
    grade              varchar(2)   not null,
    decision           varchar(15)  not null,
    roi_premium        numeric(9,6) not null,
    breakdown          jsonb        not null,
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);
create index ix_los_score_result_app on los_score_result (application_id, id desc);
