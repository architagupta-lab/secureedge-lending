-- =====================================================================
-- Reference data needed in EVERY environment: roles, permissions,
-- role-permission mapping, reason codes, lookups, first business date.
-- Change the mapping with a new migration (never edit an applied one).
-- =====================================================================

insert into sec_permission (id, code, description) values
 (1,  'ADMIN_USER:VIEW',           'View users and roles'),
 (2,  'ADMIN_USER:CREATE',         'Create users'),
 (3,  'ADMIN_USER:UPDATE',         'Update users, roles, unlock'),
 (4,  'ADMIN_PRODUCT:VIEW',        'View loan products'),
 (5,  'ADMIN_PRODUCT:CREATE',      'Create loan product versions'),
 (6,  'ADMIN_PRODUCT:UPDATE',      'Update loan product versions'),
 (7,  'AUDIT:VIEW',                'View audit trail'),
 (8,  'CUSTOMER:VIEW',             'Search and view customers (masked)'),
 (9,  'DATA_SCOPE:ALL',            'Access all branches'),
 (10, 'SYSTEM:MONITOR',            'Actuator / metrics endpoints'),
 (20, 'LOS_APPLICATION:CREATE',    'Create draft application'),
 (21, 'LOS_APPLICATION:UPDATE',    'Edit draft, manage co-applicants'),
 (22, 'LOS_APPLICATION:SUBMIT',    'Submit application'),
 (23, 'LOS_APPLICATION:CANCEL',    'Cancel application'),
 (24, 'LOS_APPLICATION:VIEW',      'View own sourced applications'),
 (25, 'LOS_APPLICATION:VIEW_BRANCH','View applications in branch subtree');

insert into sec_role (id, code, name) values
 (1,  'CUSTOMER',              'Customer (online)'),
 (2,  'BC_AGENT',              'Business Correspondent'),
 (3,  'BRANCH_OFFICER',        'Branch Officer (Maker)'),
 (4,  'CREDIT_ANALYST',        'Credit Analyst'),
 (5,  'SANCTIONING_AUTHORITY', 'Sanctioning Authority'),
 (6,  'OPERATIONS',            'Operations'),
 (7,  'COLLECTION_AGENT',      'Collection Agent'),
 (8,  'COLLECTION_MANAGER',    'Collection Manager'),
 (9,  'ACCOUNTS',              'Accounts / Finance'),
 (10, 'ADMIN',                 'System Administrator'),
 (11, 'AUDITOR',               'Auditor (read-only)');

insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('ADMIN','ADMIN_USER:VIEW'), ('ADMIN','ADMIN_USER:CREATE'), ('ADMIN','ADMIN_USER:UPDATE'),
  ('ADMIN','ADMIN_PRODUCT:VIEW'), ('ADMIN','ADMIN_PRODUCT:CREATE'), ('ADMIN','ADMIN_PRODUCT:UPDATE'),
  ('ADMIN','AUDIT:VIEW'), ('ADMIN','DATA_SCOPE:ALL'), ('ADMIN','SYSTEM:MONITOR'),

  ('BRANCH_OFFICER','LOS_APPLICATION:CREATE'), ('BRANCH_OFFICER','LOS_APPLICATION:UPDATE'),
  ('BRANCH_OFFICER','LOS_APPLICATION:SUBMIT'), ('BRANCH_OFFICER','LOS_APPLICATION:CANCEL'),
  ('BRANCH_OFFICER','LOS_APPLICATION:VIEW_BRANCH'), ('BRANCH_OFFICER','CUSTOMER:VIEW'),

  ('BC_AGENT','LOS_APPLICATION:CREATE'), ('BC_AGENT','LOS_APPLICATION:UPDATE'),
  ('BC_AGENT','LOS_APPLICATION:SUBMIT'), ('BC_AGENT','LOS_APPLICATION:CANCEL'),
  ('BC_AGENT','LOS_APPLICATION:VIEW'),

  ('CREDIT_ANALYST','LOS_APPLICATION:VIEW_BRANCH'), ('CREDIT_ANALYST','CUSTOMER:VIEW'),
  ('SANCTIONING_AUTHORITY','LOS_APPLICATION:VIEW_BRANCH'), ('SANCTIONING_AUTHORITY','CUSTOMER:VIEW'),
  ('OPERATIONS','LOS_APPLICATION:VIEW_BRANCH'),

  ('AUDITOR','AUDIT:VIEW'), ('AUDITOR','DATA_SCOPE:ALL'), ('AUDITOR','LOS_APPLICATION:VIEW_BRANCH'),
  ('AUDITOR','CUSTOMER:VIEW'), ('AUDITOR','ADMIN_USER:VIEW'), ('AUDITOR','ADMIN_PRODUCT:VIEW')
);

insert into mst_reason_code (type, code, description, sort_order) values
 ('CANCELLATION', 'CUST_NOT_INTERESTED', 'Customer no longer interested', 1),
 ('CANCELLATION', 'DUPLICATE_ENTRY',     'Duplicate entry created by mistake', 2),
 ('CANCELLATION', 'WRONG_PRODUCT',       'Wrong product selected', 3),
 ('CANCELLATION', 'OTHER',               'Other (remarks mandatory)', 99),
 ('REJECTION',    'LOW_BUREAU_SCORE',    'Bureau score below policy', 1),
 ('REJECTION',    'HIGH_FOIR',           'Obligations exceed allowed FOIR', 2),
 ('REJECTION',    'KYC_FAILED',          'KYC verification failed', 3),
 ('REJECTION',    'NEGATIVE_AREA',       'Negative pincode / area', 4),
 ('REJECTION',    'POLICY_OTHER',        'Other credit policy reason', 99);

insert into mst_lookup (type, code, description, sort_order) values
 ('LOAN_PURPOSE', 'MEDICAL',        'Medical', 1),
 ('LOAN_PURPOSE', 'EDUCATION',      'Education', 2),
 ('LOAN_PURPOSE', 'HOME_PURCHASE',  'Home purchase', 3),
 ('LOAN_PURPOSE', 'HOME_RENOVATION','Home renovation', 4),
 ('LOAN_PURPOSE', 'WEDDING',        'Wedding', 5),
 ('LOAN_PURPOSE', 'TRAVEL',         'Travel', 6),
 ('LOAN_PURPOSE', 'BUSINESS',       'Business / working capital', 7),
 ('LOAN_PURPOSE', 'VEHICLE',        'Vehicle purchase', 8),
 ('LOAN_PURPOSE', 'AGRICULTURE',    'Agriculture', 9),
 ('LOAN_PURPOSE', 'PERSONAL_OTHER', 'Other personal need', 99),
 ('EMPLOYMENT_TYPE', 'SALARIED',      'Salaried', 1),
 ('EMPLOYMENT_TYPE', 'SELF_EMPLOYED', 'Self-employed', 2),
 ('EMPLOYMENT_TYPE', 'AGRI',          'Agriculture', 3),
 ('RELATIONSHIP', 'SPOUSE',  'Spouse', 1),
 ('RELATIONSHIP', 'FATHER',  'Father', 2),
 ('RELATIONSHIP', 'MOTHER',  'Mother', 3),
 ('RELATIONSHIP', 'SIBLING', 'Brother / Sister', 4),
 ('RELATIONSHIP', 'SON',     'Son', 5),
 ('RELATIONSHIP', 'DAUGHTER','Daughter', 6),
 ('RELATIONSHIP', 'BUSINESS_PARTNER', 'Business partner', 7),
 ('RELATIONSHIP', 'OTHER',   'Other', 99);

-- First business date = the day the schema is created. EOD rolls it forward afterwards.
insert into bat_business_date (business_date, status) values (current_date, 'OPEN');
