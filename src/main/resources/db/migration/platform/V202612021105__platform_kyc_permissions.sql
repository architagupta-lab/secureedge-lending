-- KYC stage permissions (new migration; never edit applied ones).
insert into sec_permission (id, code, description) values
 (30, 'LOS_KYC:RUN',            'Run KYC / verification checks'),
 (31, 'LOS_KYC:DECIDE',         'Accept or reject KYC results needing review (not on own applications)'),
 (32, 'LOS_KYC:COMPLETE',       'Complete KYC and move the application to documents stage'),
 (33, 'LOS_APPLICATION:REJECT', 'Reject an application with a reason code');

insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('BRANCH_OFFICER','LOS_KYC:RUN'), ('BRANCH_OFFICER','LOS_KYC:DECIDE'), ('BRANCH_OFFICER','LOS_KYC:COMPLETE'),
  ('BRANCH_OFFICER','LOS_APPLICATION:REJECT'),
  ('BC_AGENT','LOS_KYC:RUN'),
  ('CREDIT_ANALYST','LOS_KYC:RUN'), ('CREDIT_ANALYST','LOS_KYC:DECIDE'), ('CREDIT_ANALYST','LOS_KYC:COMPLETE'),
  ('CREDIT_ANALYST','LOS_APPLICATION:REJECT'),
  ('SANCTIONING_AUTHORITY','LOS_APPLICATION:REJECT')
);
