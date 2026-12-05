insert into sec_permission (id, code, description) values
 (90, 'LMS_LOAN:VIEW',          'View loan accounts, schedule, ledger'),
 (91, 'LMS_DISBURSAL:CREATE',   'Request disbursal'),
 (92, 'LMS_RECEIPT:CREATE',     'Post receipts');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('OPERATIONS','LMS_LOAN:VIEW'), ('OPERATIONS','LMS_DISBURSAL:CREATE'), ('OPERATIONS','LMS_RECEIPT:CREATE'),
  ('ACCOUNTS','LMS_LOAN:VIEW'), ('ACCOUNTS','LMS_RECEIPT:CREATE'),
  ('BRANCH_OFFICER','LMS_LOAN:VIEW'), ('BRANCH_OFFICER','LMS_RECEIPT:CREATE'),
  ('CREDIT_ANALYST','LMS_LOAN:VIEW'), ('SANCTIONING_AUTHORITY','LMS_LOAN:VIEW'), ('AUDITOR','LMS_LOAN:VIEW'),
  ('COLLECTION_AGENT','LMS_LOAN:VIEW'), ('COLLECTION_MANAGER','LMS_LOAN:VIEW'), ('ADMIN','LMS_LOAN:VIEW')
) on conflict do nothing;
