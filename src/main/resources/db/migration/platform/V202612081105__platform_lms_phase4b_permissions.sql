insert into sec_permission (id, code, description) values
 (93, 'LMS_RECEIPT:REVERSE_REQUEST', 'Request a receipt reversal (maker)'),
 (94, 'LMS_RECEIPT:REVERSE_APPROVE', 'Approve a receipt reversal (checker)'),
 (95, 'LMS_NACH:RESPONSE',           'Ingest NACH / AutoPay response files');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('OPERATIONS','LMS_RECEIPT:REVERSE_REQUEST'), ('BRANCH_OFFICER','LMS_RECEIPT:REVERSE_REQUEST'),
  ('ACCOUNTS','LMS_RECEIPT:REVERSE_REQUEST'), ('ACCOUNTS','LMS_RECEIPT:REVERSE_APPROVE'),
  ('OPERATIONS','LMS_NACH:RESPONSE')
) on conflict do nothing;
