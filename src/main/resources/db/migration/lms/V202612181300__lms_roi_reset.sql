-- Floating-rate ROI reset (Blueprint 5.1.6, 10.2). Loans keep their own interest type and benchmark (copied from the
-- product version at handoff) and a spread fixed on the first reset; each reset is recorded in lms_modification.

alter table lms_loan_account add column interest_type varchar(10) not null default 'FIXED'
    check (interest_type in ('FIXED','FLOATING'));
alter table lms_loan_account add column benchmark varchar(30);
alter table lms_loan_account add column spread numeric(9,6);
alter table lms_loan_account add column roi_reset_on date;
update lms_loan_account l set interest_type = p.interest_type, benchmark = p.benchmark
from cfg_loan_product p where p.id = l.product_id;
create index ix_lms_loan_account_floating on lms_loan_account (benchmark, status) where interest_type = 'FLOATING';

alter table lms_modification add column old_roi numeric(9,6);
alter table lms_modification add column new_roi numeric(9,6);

insert into sec_permission (id, code, description) values
 (140, 'LMS_ROI_RESET:APPLY', 'Apply the benchmark ROI reset to floating-rate loans');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('OPERATIONS','LMS_ROI_RESET:APPLY'), ('ACCOUNTS','LMS_ROI_RESET:APPLY')
) on conflict do nothing;
