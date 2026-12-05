-- IRACP (Blueprint 8.1 cfg_asset_class_rule / cfg_provision_rate, 8.3 lms_asset_classification / lms_provision).
create table cfg_asset_class_rule (
    id           bigint      primary key,
    kind         varchar(10) not null check (kind in ('DPD','NPA_AGE')),
    asset_class  varchar(15) not null,
    from_value   int         not null,
    to_value     int,
    active       boolean     not null default true
);
-- DPD bands in days (inclusive); NPA age bands in months since the NPA date ([from, to)).
insert into cfg_asset_class_rule values
 (1, 'DPD', 'SMA_0', 1, 30, true), (2, 'DPD', 'SMA_1', 31, 60, true), (3, 'DPD', 'SMA_2', 61, 90, true),
 (4, 'DPD', 'NPA', 91, null, true),
 (10, 'NPA_AGE', 'SUB_STANDARD', 0, 12, true), (11, 'NPA_AGE', 'DOUBTFUL_1', 12, 24, true),
 (12, 'NPA_AGE', 'DOUBTFUL_2', 24, 48, true), (13, 'NPA_AGE', 'DOUBTFUL_3', 48, null, true);

create table cfg_provision_rate (
    asset_class     varchar(15)  primary key,
    secured_rate    numeric(7,4) not null,
    unsecured_rate  numeric(7,4) not null
);
-- Blueprint 5.1.5 table (confirm against the bank's board-approved provisioning policy).
insert into cfg_provision_rate values
 ('STANDARD', 0.40, 0.40), ('SUB_STANDARD', 15, 25), ('DOUBTFUL_1', 25, 100), ('DOUBTFUL_2', 40, 100),
 ('DOUBTFUL_3', 100, 100), ('LOSS', 100, 100);

create table lms_asset_classification (
    id               bigint generated always as identity primary key,
    loan_account_id  bigint      not null references lms_loan_account (id),
    business_date    date        not null,
    asset_class      varchar(15) not null,
    npa_date         date,
    dpd              int         not null,
    unique (loan_account_id, business_date)
);

create table lms_provision (
    id                 bigint generated always as identity primary key,
    loan_account_id    bigint        not null references lms_loan_account (id),
    as_of_date         date          not null,
    asset_class        varchar(15)   not null,
    exposure           numeric(18,2) not null,
    security_value     numeric(18,2),
    secured_portion    numeric(18,2) not null,
    unsecured_portion  numeric(18,2) not null,
    secured_rate       numeric(7,4)  not null,
    unsecured_rate     numeric(7,4)  not null,
    provision          numeric(18,2) not null,
    movement           numeric(18,2) not null,
    unique (loan_account_id, as_of_date)
);

insert into acc_gl_code values
 ('INTEREST_SUSPENSE', '2504001', 'Interest suspense (NPA unrealised interest)', true),
 ('PROVISION_EXPENSE', '5101001', 'Provision for loan losses (P&L)', true),
 ('PROVISION_RESERVE', '1499001', 'Loan loss provision (contra asset)', true);
