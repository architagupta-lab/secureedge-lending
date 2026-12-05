-- Stage 5/6 platform config (Blueprint 8.1): policy rules, delegation matrix, work queue, product charges.

create table cfg_policy_rule (
    id                  bigint generated always as identity primary key,
    product_code        varchar(30),                       -- null = all products
    rule_code           varchar(40)  not null,
    rule_version        int          not null,
    description         varchar(200) not null,
    expression          varchar(500) not null,
    severity            varchar(12)  not null check (severity in ('HARD_REJECT','DEVIATION')),
    deviation_level     int check (deviation_level between 1 and 3),
    reject_reason_code  varchar(30),
    effective_from      date         not null,
    active              boolean      not null default true,
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0,
    check ((severity = 'DEVIATION' and deviation_level is not null) or (severity = 'HARD_REJECT' and reject_reason_code is not null))
);
create unique index ux_cfg_policy_rule_version on cfg_policy_rule (coalesce(product_code, '*'), rule_code, rule_version);

-- Default credit policy (indicative - confirm every threshold with the bank's credit policy before UAT).
insert into cfg_policy_rule (product_code, rule_code, rule_version, description, expression, severity, deviation_level, reject_reason_code, effective_from) values
 (null, 'MIN_AGE',            1, 'Applicant at least 21 years old',                    'applicantAge >= 21',                         'DEVIATION', 1, null, date '2026-01-01'),
 (null, 'AGE_AT_MATURITY',    1, 'Age at loan maturity at most 60',                    'ageAtMaturity <= 60',                        'DEVIATION', 1, null, date '2026-01-01'),
 (null, 'NEW_TO_CREDIT',      1, 'Applicant has a bureau history',                     'bureauScore != null',                        'DEVIATION', 1, null, date '2026-01-01'),
 (null, 'MIN_BUREAU_SCORE',   1, 'Bureau score at least 700',                          'bureauScore == null or bureauScore >= 700',  'DEVIATION', 2, null, date '2026-01-01'),
 (null, 'MAX_FOIR',           1, 'FOIR within product limit',                          'foirPct <= maxFoirPct',                      'DEVIATION', 2, null, date '2026-01-01'),
 (null, 'WITHIN_ELIGIBILITY', 1, 'Requested amount within computed eligibility',       'requestedAmount <= eligibleAmount',          'DEVIATION', 2, null, date '2026-01-01'),
 (null, 'MAX_LTV',            1, 'LTV within product limit (secured loans)',           'ltvPct == null or ltvPct <= maxLtvPct',      'DEVIATION', 3, null, date '2026-01-01'),
 (null, 'NO_ADVERSE_HISTORY', 1, 'No settled / written-off accounts',                  '!adverseHistory',                            'DEVIATION', 3, null, date '2026-01-01'),
 (null, 'ENQUIRY_VELOCITY',   1, 'At most 4 bureau enquiries in 6 months',             'enquiries6m <= 4',                           'DEVIATION', 1, null, date '2026-01-01'),
 (null, 'KYC_OVERRIDE',       1, 'No KYC result accepted by officer override',         '!kycOverridden',                             'DEVIATION', 1, null, date '2026-01-01'),
 (null, 'SEVERE_DPD',         1, 'No 60+ DPD in the last 12 months',                   'maxDpd12m < 60',                             'HARD_REJECT', null, 'DPD_HISTORY', date '2026-01-01');

-- Delegation of powers (Blueprint 10.9). Approver level = the approver's own branch type.
create table cfg_delegation_matrix (
    id                   bigint        primary key,
    product_code         varchar(30),
    role_code            varchar(40)   not null,
    branch_type          varchar(10)   not null check (branch_type in ('BRANCH','RO','HO')),
    max_amount           numeric(18,2) not null,
    max_deviation_level  int           not null check (max_deviation_level between 0 and 3),
    rank                 int           not null,
    active               boolean       not null default true
);
insert into cfg_delegation_matrix values
 (1, null, 'SANCTIONING_AUTHORITY', 'BRANCH',    500000.00, 1, 1, true),
 (2, null, 'SANCTIONING_AUTHORITY', 'RO',       2500000.00, 2, 2, true),
 (3, null, 'SANCTIONING_AUTHORITY', 'HO',      50000000.00, 3, 3, true);

create table wf_task (
    id                    bigint generated always as identity primary key,
    entity_type           varchar(30)  not null,
    entity_id             bigint       not null,
    reference             varchar(60),
    stage                 varchar(30)  not null,
    assigned_role         varchar(40)  not null,
    assigned_branch_type  varchar(10),
    branch_id             bigint       not null,
    assigned_user         bigint,
    status                varchar(10)  not null check (status in ('OPEN','DONE')),
    due_at                timestamptz,
    action                varchar(30),
    closed_by             bigint,
    closed_at             timestamptz,
    remarks               varchar(500),
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);
create index ix_wf_task_queue on wf_task (status, assigned_role, branch_id);
create index ix_wf_task_entity on wf_task (entity_type, entity_id, status);

-- Product charges (Blueprint 8.1 cfg_product_charge); dev values are seeded with the dev products.
create table cfg_product_charge (
    id              bigint        primary key,
    product_code    varchar(30)   not null,
    charge_code     varchar(30)   not null,
    calc_type       varchar(10)   not null check (calc_type in ('FLAT','PERCENT')),
    value           numeric(12,4) not null,
    min_amount      numeric(18,2),
    max_amount      numeric(18,2),
    gst_applicable  boolean       not null default true,
    active          boolean       not null default true,
    unique (product_code, charge_code)
);

insert into mst_reason_code (type, code, description, sort_order) values
 ('REJECTION', 'DPD_HISTORY',        'Serious delinquency (60+ DPD) in the last 12 months', 6),
 ('REJECTION', 'DEVIATION_REJECTED', 'Policy deviation not approved', 7),
 ('REJECTION', 'SANCTION_DECLINED',  'Declined by sanctioning authority', 8);

insert into sec_permission (id, code, description) values
 (60, 'ADMIN_POLICY:VIEW',      'View credit policy rules and delegation'),
 (61, 'ADMIN_POLICY:UPDATE',    'Add policy rule versions'),
 (62, 'LOS_UW:POLICY_CHECK',    'Run policy rules'),
 (63, 'LOS_UW:APPRAISE',        'Write the appraisal note and justify deviations'),
 (64, 'LOS_UW:SUBMIT',          'Submit to deviation approval / sanction'),
 (65, 'LOS_DEVIATION:DECIDE',   'Approve / reject deviations within delegation'),
 (66, 'LOS_SANCTION:DECIDE',    'Approve / reject / send back / recommend within delegation'),
 (67, 'LOS_QUERY:RESOLVE',      'Answer a sanction query and send the case back');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('ADMIN','ADMIN_POLICY:VIEW'), ('ADMIN','ADMIN_POLICY:UPDATE'), ('AUDITOR','ADMIN_POLICY:VIEW'),
  ('CREDIT_ANALYST','LOS_UW:POLICY_CHECK'), ('CREDIT_ANALYST','LOS_UW:APPRAISE'), ('CREDIT_ANALYST','LOS_UW:SUBMIT'),
  ('CREDIT_ANALYST','LOS_QUERY:RESOLVE'), ('BRANCH_OFFICER','LOS_QUERY:RESOLVE'),
  ('SANCTIONING_AUTHORITY','LOS_DEVIATION:DECIDE'), ('SANCTIONING_AUTHORITY','LOS_SANCTION:DECIDE'),
  ('SANCTIONING_AUTHORITY','LOS_APPLICATION:REJECT'), ('SANCTIONING_AUTHORITY','ADMIN_POLICY:VIEW')
) on conflict do nothing;   -- SANCTIONING_AUTHORITY already had LOS_APPLICATION:REJECT (V202612021105)
