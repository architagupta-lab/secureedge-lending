-- =====================================================================
-- DEV / LOCAL ONLY (loaded only by the local and dev profiles).
-- Idempotent: safe to re-run. Never add this location in uat/prod.
-- All seed users have password  Secure@123  (BCrypt cost 12).
-- =====================================================================

-- Branch hierarchy: HO -> RO -> branches
insert into mst_branch (code, name, ifsc, type, parent_id) values
 ('HO001', 'Head Office, Patna', 'SEDG0000001', 'HO', null)
on conflict (code) do nothing;
insert into mst_branch (code, name, ifsc, type, parent_id)
select v.code, v.name, v.ifsc, 'RO', (select id from mst_branch where code = 'HO001')
from (values ('RO-BIH', 'Regional Office Bihar', null), ('RO-DEL', 'Regional Office Delhi', null))
     as v(code, name, ifsc)
on conflict (code) do nothing;
insert into mst_branch (code, name, ifsc, type, parent_id)
select v.code, v.name, v.ifsc, 'BRANCH', (select id from mst_branch where code = v.ro)
from (values ('PAT001', 'Patna Main Branch', 'SEDG0000101', 'RO-BIH'),
             ('PAT002', 'Patna Boring Road', 'SEDG0000102', 'RO-BIH'),
             ('GAY001', 'Gaya Branch',       'SEDG0000103', 'RO-BIH'),
             ('DEL001', 'Delhi Connaught Place', 'SEDG0000201', 'RO-DEL'))
     as v(code, name, ifsc, ro)
on conflict (code) do nothing;

-- Products (max_foir / max_ltv set here as well: on a fresh database this repeatable script runs
-- AFTER the versioned migration that added those columns, so that migration's UPDATEs found no rows).
insert into cfg_loan_product (code, name, category, secured, min_amount, max_amount, min_tenure_months,
    max_tenure_months, interest_type, interest_method, benchmark, spread, card_rate, emi_rounding, effective_from,
    max_foir, max_ltv)
values
 ('PL_SALARIED', 'Personal Loan - Salaried', 'PERSONAL', false, 50000, 2500000, 12, 60,
  'FIXED', 'REDUCING', null, null, 11.500000, 'NEAREST_RUPEE', date '2026-01-01', 0.5000, null),
 ('HL_STANDARD', 'Home Loan', 'HOME', true, 500000, 50000000, 60, 360,
  'FLOATING', 'REDUCING', 'REPO', 2.750000, 8.750000, 'NEAREST_RUPEE', date '2026-01-01', 0.6000, 0.8000),
 ('GL_GOLD', 'Gold Loan', 'GOLD', true, 10000, 2000000, 3, 36,
  'FIXED', 'REDUCING', null, null, 9.500000, 'NEAREST_RUPEE', date '2026-01-01', 0.5000, 0.7500)
on conflict (code, effective_from) do update set max_foir = excluded.max_foir, max_ltv = excluded.max_ltv;

-- Product charges (dev values; confirm with the bank's schedule of charges)
insert into cfg_product_charge (id, product_code, charge_code, calc_type, value, min_amount, max_amount, gst_applicable) values
 (1, 'PL_SALARIED', 'PROCESSING_FEE', 'PERCENT', 1.5000, 1000, 10000, true),
 (2, 'HL_STANDARD', 'PROCESSING_FEE', 'PERCENT', 0.5000, 5000, 15000, true),
 (3, 'GL_GOLD',     'PROCESSING_FEE', 'PERCENT', 0.2500, 250, null, true),
 -- Penal / bounce: flat, not capitalised. GST off pending the bank's tax opinion on penal charges.
 (4, 'PL_SALARIED', 'PENAL_CHARGE',  'FLAT', 300, null, null, false),
 (5, 'PL_SALARIED', 'BOUNCE_CHARGE', 'FLAT', 500, null, null, false),
 (6, 'HL_STANDARD', 'PENAL_CHARGE',  'FLAT', 500, null, null, false),
 (7, 'HL_STANDARD', 'BOUNCE_CHARGE', 'FLAT', 500, null, null, false),
 (8, 'GL_GOLD',     'PENAL_CHARGE',  'FLAT', 200, null, null, false),
 (9, 'GL_GOLD',     'BOUNCE_CHARGE', 'FLAT', 300, null, null, false),
 -- Foreclosure / part-prepayment: fixed-rate products only (floating-rate loans to individuals: none, RBI).
 (10, 'PL_SALARIED', 'FORECLOSURE_CHARGE', 'PERCENT', 4.0000, null, null, true),
 (11, 'PL_SALARIED', 'PREPAYMENT_CHARGE',  'PERCENT', 2.0000, null, null, true),
 (12, 'GL_GOLD',     'FORECLOSURE_CHARGE', 'PERCENT', 1.0000, null, null, true),
 -- Task 32 demo values (replace with the bank's schedule of charges)
 (13, 'PL_SALARIED', 'DUE_DATE_CHANGE_CHARGE', 'FLAT', 500, null, null, true),
 (14, 'PL_SALARIED', 'NOC_DUPLICATE_CHARGE',   'FLAT', 500, null, null, true),
 (15, 'PL_SALARIED', 'SOA_CHARGE',             'FLAT', 200, null, null, true),
 (16, 'PL_SALARIED', 'INTEREST_CERT_CHARGE',   'FLAT', 200, null, null, true),
 (17, 'PL_SALARIED', 'SCHEDULE_COPY_CHARGE',   'FLAT', 200, null, null, true),
 (18, 'PL_SALARIED', 'DOCUMENT_COPY_CHARGE',   'FLAT', 500, null, null, true),
 (19, 'PL_SALARIED', 'MANDATE_SWAP_CHARGE',    'FLAT', 300, null, null, true),
 (20, 'HL_STANDARD', 'CERSAI_CHARGE',          'FLAT', 100, null, null, true),
 (21, 'HL_STANDARD', 'LEGAL_VERIFICATION_CHARGE', 'FLAT', 3000, null, null, true),
 (22, 'HL_STANDARD', 'VALUATION_CHARGE',       'FLAT', 2500, null, null, true),
 (23, 'HL_STANDARD', 'SOA_CHARGE',             'FLAT', 200, null, null, true),
 (24, 'GL_GOLD',     'SOA_CHARGE',             'FLAT', 100, null, null, true)
on conflict (product_code, charge_code) do nothing;

-- Users (password Secure@123)
insert into sec_user (username, full_name, email, branch_id, status, password_hash, password_changed_at,
    must_change_password)
select v.username, v.full_name, v.email, (select id from mst_branch where code = v.branch), 'ACTIVE',
       '$2a$12$UVQS8k/H83siLSbgLilH5uo7LujUuCxu/UmIged6HbhNIeKdXuEka', now(), false
from (values ('admin',   'System Admin',          'admin@secureedge.local',   'HO001'),
             ('maker',   'Ravi Branch Officer',   'maker@secureedge.local',   'PAT001'),
             ('maker2',  'Neha Branch Officer',   'maker2@secureedge.local',  'DEL001'),
             ('analyst', 'Amit Credit Analyst',   'analyst@secureedge.local', 'RO-BIH'),
             ('bcagent', 'Suresh BC Agent',       'bc@secureedge.local',      'PAT001'),
             ('auditor', 'Internal Auditor',      'audit@secureedge.local',   'HO001'),
             ('bm',      'Priya Branch Manager',  'bm@secureedge.local',      'PAT001'),
             ('rm',      'Vikram Regional Mgr',   'rm@secureedge.local',      'RO-BIH'),
             ('hocc',    'HO Credit Committee',   'hocc@secureedge.local',    'HO001'),
             ('ops',     'Meena Operations',      'ops@secureedge.local',     'PAT001'),
             ('accounts','Rakesh Accounts',       'accounts@secureedge.local','PAT001'),
             ('agent1',  'Sohan Collection',      'agent1@secureedge.local',  'PAT001'),
             ('agent2',  'Rekha Collection',      'agent2@secureedge.local',  'PAT001'),
             ('cmgr',    'Anil Collections Mgr',  'cmgr@secureedge.local',    'RO-BIH'))
     as v(username, full_name, email, branch)
where not exists (select 1 from sec_user u where lower(u.username) = v.username);

insert into sec_user_role (user_id, role_id)
select u.id, r.id from sec_user u join sec_role r on (u.username, r.code) in (
  ('admin','ADMIN'), ('maker','BRANCH_OFFICER'), ('maker2','BRANCH_OFFICER'),
  ('analyst','CREDIT_ANALYST'), ('bcagent','BC_AGENT'), ('auditor','AUDITOR'),
  ('bm','SANCTIONING_AUTHORITY'), ('rm','SANCTIONING_AUTHORITY'), ('hocc','SANCTIONING_AUTHORITY'),
  ('ops','OPERATIONS'), ('accounts','ACCOUNTS'),
  ('agent1','COLLECTION_AGENT'), ('agent2','COLLECTION_AGENT'), ('cmgr','COLLECTION_MANAGER'))
on conflict do nothing;

-- Task 38 demo master rows (DEV ONLY - production loads the India Post pincode file and the RBI IFSC file).
insert into mst_pincode (pincode, city, district, state_code, state_name) values
 ('800001', 'Patna',     'Patna',       'BR', 'Bihar'),
 ('800013', 'Patna',     'Patna',       'BR', 'Bihar'),
 ('823001', 'Gaya',      'Gaya',        'BR', 'Bihar'),
 ('842001', 'Muzaffarpur', 'Muzaffarpur', 'BR', 'Bihar'),
 ('110001', 'New Delhi', 'New Delhi',   'DL', 'Delhi'),
 ('400001', 'Mumbai',    'Mumbai',      'MH', 'Maharashtra')
on conflict do nothing;
insert into mst_ifsc (ifsc, bank_code, bank_name, branch_name, city, district, state_name) values
 ('SEDG0000001', 'SEDG', 'SecureEdge Demo Bank', 'Head Office, Patna',    'Patna',     'Patna',     'Bihar'),
 ('SEDG0000101', 'SEDG', 'SecureEdge Demo Bank', 'Patna Main Branch',     'Patna',     'Patna',     'Bihar'),
 ('SEDG0000102', 'SEDG', 'SecureEdge Demo Bank', 'Patna Boring Road',     'Patna',     'Patna',     'Bihar'),
 ('SEDG0000103', 'SEDG', 'SecureEdge Demo Bank', 'Gaya Branch',           'Gaya',      'Gaya',      'Bihar'),
 ('SEDG0000123', 'SEDG', 'SecureEdge Demo Bank', 'Test Branch',           'Patna',     'Patna',     'Bihar'),
 ('SEDG0000201', 'SEDG', 'SecureEdge Demo Bank', 'Delhi Connaught Place', 'New Delhi', 'New Delhi', 'Delhi'),
 ('SBIN0001234', 'SBIN', 'State Bank of India',  'Patna Main',            'Patna',     'Patna',     'Bihar'),
 ('SBIN0000001', 'SBIN', 'State Bank of India',  'Kolkata Main',          'Kolkata',   'Kolkata',   'West Bengal'),
 ('HDFC0000001', 'HDFC', 'HDFC Bank',            'Mumbai Sandoz House',   'Mumbai',    'Mumbai',    'Maharashtra')
on conflict do nothing;
