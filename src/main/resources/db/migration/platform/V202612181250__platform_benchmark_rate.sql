-- External benchmark rates for floating-rate loans (Blueprint 5.1.6 ROI reset; cfg_loan_product.benchmark).
create table cfg_benchmark_rate (
    id              bigint generated always as identity primary key,
    benchmark       varchar(30)   not null,
    rate            numeric(9,6)  not null check (rate > 0),
    effective_from  date          not null,
    remarks         varchar(300),
    status          varchar(10)   not null check (status in ('PENDING','APPROVED','REJECTED')),
    created_by      bigint        not null,
    created_at      timestamptz   not null,
    approved_by     bigint,
    approved_at     timestamptz
);
create index ix_cfg_benchmark_rate_lookup on cfg_benchmark_rate (benchmark, status, effective_from);
create unique index ux_cfg_benchmark_rate_live on cfg_benchmark_rate (benchmark, effective_from)
    where status in ('PENDING','APPROVED');

insert into sec_permission (id, code, description) values
 (137, 'ADMIN_BENCHMARK:VIEW',    'View benchmark rates'),
 (138, 'ADMIN_BENCHMARK:CREATE',  'Enter a benchmark rate (maker)'),
 (139, 'ADMIN_BENCHMARK:APPROVE', 'Approve or reject a benchmark rate (checker)');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('ADMIN','ADMIN_BENCHMARK:VIEW'), ('ADMIN','ADMIN_BENCHMARK:CREATE'),
  ('ACCOUNTS','ADMIN_BENCHMARK:VIEW'), ('ACCOUNTS','ADMIN_BENCHMARK:APPROVE'),
  ('OPERATIONS','ADMIN_BENCHMARK:VIEW'), ('AUDITOR','ADMIN_BENCHMARK:VIEW')
) on conflict do nothing;
