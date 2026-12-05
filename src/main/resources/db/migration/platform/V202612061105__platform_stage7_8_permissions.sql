insert into sec_permission (id, code, description) values
 (70, 'LOS_KFS:ACCEPT',        'Show KFS and record customer acceptance (OTP)'),
 (71, 'LOS_DOCS:GENERATE',     'Re-generate sanction letter / KFS / agreement'),
 (72, 'LOS_ESIGN:INITIATE',    'Start eSign of the loan agreement'),
 (73, 'LOS_MANDATE:REGISTER',  'Register e-NACH / UPI AutoPay mandate'),
 (74, 'LOS_PREDISB:CLEAR',     'Clear pre-disbursal conditions'),
 (75, 'LOS_PREDISB:READY',     'Mark ready for disbursal (LMS handoff)');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('BRANCH_OFFICER','LOS_KFS:ACCEPT'), ('BRANCH_OFFICER','LOS_ESIGN:INITIATE'), ('BRANCH_OFFICER','LOS_MANDATE:REGISTER'),
  ('BRANCH_OFFICER','LOS_DOCS:GENERATE'),
  ('BC_AGENT','LOS_KFS:ACCEPT'), ('BC_AGENT','LOS_ESIGN:INITIATE'),
  ('CREDIT_ANALYST','LOS_DOCS:GENERATE'),
  ('OPERATIONS','LOS_MANDATE:REGISTER'), ('OPERATIONS','LOS_PREDISB:CLEAR'), ('OPERATIONS','LOS_PREDISB:READY'),
  ('OPERATIONS','CUSTOMER:VIEW')
) on conflict do nothing;
insert into mst_lookup (type, code, description, sort_order) values
 ('DOCUMENT_TYPE', 'SANCTION_LETTER',  'Sanction letter (system generated)', 50),
 ('DOCUMENT_TYPE', 'KFS',              'Key Fact Statement (system generated)', 51),
 ('DOCUMENT_TYPE', 'LOAN_AGREEMENT',   'Loan agreement (system generated)', 52),
 ('DOCUMENT_TYPE', 'SIGNED_AGREEMENT', 'eSigned loan agreement', 53);
