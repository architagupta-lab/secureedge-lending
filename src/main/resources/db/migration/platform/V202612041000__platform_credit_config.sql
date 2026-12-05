-- Credit configuration (Blueprint 8.1): product FOIR/LTV limits, scorecards, permissions, reason code.

-- Product limits used by eligibility (Blueprint 10.6). Existing product versions get a safe default.
alter table cfg_loan_product add column max_foir numeric(5,4) not null default 0.5000 check (max_foir > 0 and max_foir <= 1);
alter table cfg_loan_product add column max_ltv  numeric(5,4) check (max_ltv is null or (max_ltv > 0 and max_ltv <= 1));
update cfg_loan_product set max_foir = 0.6000, max_ltv = 0.8000 where category = 'HOME';
update cfg_loan_product set max_ltv = 0.7500 where category = 'GOLD';       -- RBI gold loan LTV cap (confirm current circular)
update cfg_loan_product set max_ltv = 0.8500 where category = 'VEHICLE';

-- Scorecards (Blueprint 10.7). product_code null = default for all products. Versions are immutable:
-- change = insert a new version with a later effective_from; the version used is stored on each result.
create table cfg_scorecard (
    id              bigint      primary key,
    code            varchar(30) not null,
    version         int         not null,
    product_code    varchar(30),
    effective_from  date        not null,
    active          boolean     not null default true,
    description     varchar(200),
    unique (code, version)
);
create table cfg_scorecard_param (
    id            bigint      primary key,
    scorecard_id  bigint      not null references cfg_scorecard (id),
    param_code    varchar(30) not null,
    weight        int         not null check (weight > 0),
    sort_order    int         not null,
    unique (scorecard_id, param_code)
);
create table cfg_scorecard_band (
    id           bigint        primary key,
    param_id     bigint        not null references cfg_scorecard_param (id),
    from_value   numeric(12,4),
    to_value     numeric(12,4),             -- exclusive; null = no upper limit
    for_missing  boolean       not null default false,
    points       int           not null check (points between 0 and 100),
    label        varchar(40)   not null
);
create table cfg_scorecard_grade (
    id            bigint       primary key,
    scorecard_id  bigint       not null references cfg_scorecard (id),
    grade         varchar(2)   not null,
    min_score     numeric(5,2) not null,
    decision      varchar(15)  not null check (decision in ('NORMAL','RISK_PREMIUM','AUTO_REJECT')),
    roi_premium   numeric(9,6) not null default 0,
    unique (scorecard_id, grade)
);

insert into cfg_scorecard values (1, 'STD_RETAIL', 1, null, date '2026-01-01', true, 'Standard retail scorecard');
insert into cfg_scorecard_param values
 (1, 1, 'BUREAU_SCORE', 40, 1), (2, 1, 'AGE', 10, 2), (3, 1, 'FOIR_PCT', 25, 3),
 (4, 1, 'MAX_DPD_12M', 15, 4), (5, 1, 'ENQUIRIES_6M', 10, 5);
insert into cfg_scorecard_band (id, param_id, from_value, to_value, for_missing, points, label) values
 (1, 1, null, null, true, 40, 'No bureau history'), (2, 1, 300, 650, false, 10, '300-649'),
 (3, 1, 650, 700, false, 40, '650-699'), (4, 1, 700, 750, false, 65, '700-749'),
 (5, 1, 750, 800, false, 85, '750-799'), (6, 1, 800, null, false, 100, '800+'),
 (10, 2, 18, 25, false, 50, '18-24'), (11, 2, 25, 36, false, 80, '25-35'), (12, 2, 36, 51, false, 100, '36-50'),
 (13, 2, 51, 61, false, 70, '51-60'), (14, 2, 61, null, false, 40, '61+'),
 (20, 3, 0, 30, false, 100, 'below 30%'), (21, 3, 30, 40, false, 80, '30-40%'), (22, 3, 40, 50, false, 60, '40-50%'),
 (23, 3, 50, 60, false, 30, '50-60%'), (24, 3, 60, null, false, 0, '60%+'),
 (30, 4, 0, 1, false, 100, 'no delays'), (31, 4, 1, 31, false, 50, '1-30 DPD'), (32, 4, 31, 61, false, 20, '31-60 DPD'),
 (33, 4, 61, null, false, 0, '61+ DPD'),
 (40, 5, 0, 2, false, 100, '0-1'), (41, 5, 2, 4, false, 70, '2-3'), (42, 5, 4, 7, false, 40, '4-6'),
 (43, 5, 7, null, false, 10, '7+');
insert into cfg_scorecard_grade values
 (1, 1, 'A', 85, 'NORMAL', 0), (2, 1, 'B', 70, 'NORMAL', 0), (3, 1, 'C', 55, 'RISK_PREMIUM', 1.000000),
 (4, 1, 'D', 40, 'RISK_PREMIUM', 2.000000), (5, 1, 'E', 0, 'AUTO_REJECT', 0);

insert into mst_reason_code (type, code, description, sort_order) values
 ('REJECTION', 'SCORECARD_REJECT', 'Credit scorecard grade below policy (auto-reject band)', 5);

insert into sec_permission (id, code, description) values
 (50, 'LOS_CREDIT:CONSENT',    'Record customer consent for bureau pull'),
 (51, 'LOS_CREDIT:BUREAU',     'Pull / reuse credit bureau reports, adjust obligations'),
 (52, 'LOS_CREDIT:COLLATERAL', 'Record collateral and valuation'),
 (53, 'LOS_CREDIT:ASSESS',     'Run eligibility and scorecard'),
 (54, 'LOS_CREDIT:COMPLETE',   'Send a credit-assessed application to underwriting');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('BRANCH_OFFICER','LOS_CREDIT:CONSENT'), ('BRANCH_OFFICER','LOS_CREDIT:BUREAU'), ('BRANCH_OFFICER','LOS_CREDIT:COLLATERAL'),
  ('BC_AGENT','LOS_CREDIT:CONSENT'),
  ('CREDIT_ANALYST','LOS_CREDIT:CONSENT'), ('CREDIT_ANALYST','LOS_CREDIT:BUREAU'), ('CREDIT_ANALYST','LOS_CREDIT:COLLATERAL'),
  ('CREDIT_ANALYST','LOS_CREDIT:ASSESS'), ('CREDIT_ANALYST','LOS_CREDIT:COMPLETE')
);
