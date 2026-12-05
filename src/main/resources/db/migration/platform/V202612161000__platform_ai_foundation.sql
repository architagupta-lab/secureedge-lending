-- AI layer foundation (Blueprint 16.1, 16.7, 16.8). Absence of a cfg_ai_feature row means OFF.
create table cfg_ai_feature (
    id                    bigint generated always as identity primary key,
    feature_code          varchar(40)  not null,
    scope_type            varchar(10)  not null check (scope_type in ('GLOBAL','PRODUCT','BRANCH','CHANNEL')),
    scope_id              varchar(40)  not null default '*',
    mode                  varchar(10)  not null check (mode in ('OFF','SHADOW','ASSIST','AUTO')),
    confidence_threshold  numeric(5,4) not null default 0.9000 check (confidence_threshold between 0 and 1),
    provider              varchar(40)  not null default 'RULES',
    model_version         varchar(40)  not null default 'rules-1',
    prompt_version        varchar(40)  not null default 'v1',
    daily_cost_limit      numeric(12,2),
    allowed_hours         varchar(20),
    languages             varchar(100),
    fallback_action       varchar(200),
    effective_from        date         not null,
    created_by            bigint,
    created_at            timestamptz  not null default now(),
    unique (feature_code, scope_type, scope_id, effective_from)
);

create table cfg_ai_feature_change (
    id            bigint generated always as identity primary key,
    feature_code  varchar(40)  not null,
    payload       jsonb        not null,
    reason        varchar(300) not null,
    requested_by  bigint       not null,
    requested_at  timestamptz  not null,
    approved_by   bigint,
    approved_at   timestamptz,
    status        varchar(10)  not null check (status in ('REQUESTED','APPROVED','REJECTED'))
);
create index ix_cfg_ai_feature_change_pending on cfg_ai_feature_change (status);

create table cfg_ai_global (
    id           int          primary key check (id = 1),
    kill_switch  boolean      not null,
    reason       varchar(300),
    changed_by   bigint,
    changed_at   timestamptz
);
insert into cfg_ai_global (id, kill_switch) values (1, false);

create table ai_model_registry (
    id                     bigint generated always as identity primary key,
    model_code             varchar(40)  not null,
    version                varchar(40)  not null,
    type                   varchar(10)  not null check (type in ('LLM','ML','OCR','FACE','SPEECH','RULES')),
    owner                  varchar(100) not null,
    validation_report_ref  varchar(200),
    approved_by            varchar(100),
    status                 varchar(10)  not null check (status in ('DRAFT','APPROVED','RETIRED')),
    unique (model_code, version)
);
-- the built-in on-premise rules provider (no customer data leaves the bank)
insert into ai_model_registry (model_code, version, type, owner, validation_report_ref, approved_by, status)
values ('RULES', 'rules-1', 'RULES', 'SecureEdge platform team', 'docs/AI.md', 'platform team', 'APPROVED');

create table ai_inference_log (
    id               bigint generated always as identity primary key,
    feature_code     varchar(40)   not null,
    entity_type      varchar(40),
    entity_id        bigint,
    mode             varchar(10)   not null,
    status           varchar(20)   not null,
    provider         varchar(40),
    input_ref        varchar(64),
    input_masked     text,
    output           jsonb,
    confidence       numeric(5,4),
    reasons          jsonb,
    latency_ms       int,
    cost             numeric(12,4) not null default 0,
    model_version    varchar(40),
    prompt_version   varchar(40),
    applied          boolean       not null,
    at               timestamptz   not null
);
create index ix_ai_inference_log_feature on ai_inference_log (feature_code, at);
create index ix_ai_inference_log_entity on ai_inference_log (entity_id, entity_type);

create table ai_feedback (
    id               bigint generated always as identity primary key,
    inference_id     bigint       not null references ai_inference_log (id),
    user_id          bigint       not null,
    action           varchar(10)  not null check (action in ('ACCEPTED','EDITED','REJECTED')),
    corrected_value  jsonb,
    reason           varchar(500),
    at               timestamptz  not null default now(),
    unique (inference_id, user_id)
);
create index ix_ai_feedback_inference on ai_feedback (inference_id);

insert into sec_permission (id, code, description) values
 (120, 'AI_CONFIG:VIEW',   'View AI feature switches, monitoring and model registry'),
 (121, 'AI_CONFIG:UPDATE', 'Request / approve AI switch changes (maker-checker) and use the kill switch');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('ADMIN','AI_CONFIG:VIEW'), ('ADMIN','AI_CONFIG:UPDATE'), ('AUDITOR','AI_CONFIG:VIEW')
) on conflict do nothing;

-- automatic OFF (error rate / cost limit, Blueprint 16.8); cleared when an approved switch change re-enables the feature
create table ai_feature_suspension (
    id            bigint generated always as identity primary key,
    feature_code  varchar(40)  not null,
    reason        varchar(300) not null,
    suspended_at  timestamptz  not null,
    cleared_at    timestamptz,
    cleared_by    bigint
);
create unique index ux_ai_feature_suspension_active on ai_feature_suspension (feature_code) where cleared_at is null;
