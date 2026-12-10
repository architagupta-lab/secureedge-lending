-- Task 36: DP note + schedule of charges documents, customer language (Hindi KFS / SMS), bank legal text for the agreement.

-- Customer's language for documents and SMS, one row per application (default English when there is no row).
create table los_language_preference (
    id              bigint generated always as identity primary key,
    application_id  bigint       not null unique references los_application (id),
    language        varchar(5)   not null check (language in ('en','hi')),
    remarks         varchar(200),
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0
);

-- Bank's legal clauses printed in the loan agreement and the DP note. Changed only through config maker-checker
-- (config type LEGAL_CLAUSE). legal_ref = the legal team's approval reference; PLACEHOLDER marks text not yet approved.
create table cfg_legal_clause (
    id              bigint generated always as identity primary key,
    document_type   varchar(30)   not null check (document_type in ('LOAN_AGREEMENT','DP_NOTE')),
    language        varchar(5)    not null check (language in ('en','hi')),
    clause_no       int           not null check (clause_no between 1 and 99),
    title           varchar(150)  not null,
    body            varchar(4000) not null,
    legal_ref       varchar(60)   not null default 'PLACEHOLDER',
    active          boolean       not null default true,
    created_at timestamptz not null default now(), created_by bigint, updated_at timestamptz, updated_by bigint,
    version bigint not null default 0,
    unique (document_type, language, clause_no)
);

-- New documents of a KFS set. Nullable: sets generated before task 36 do not have them (regenerate to get them).
alter table los_kfs add column dp_note_doc_id   bigint;
alter table los_kfs add column charges_doc_id   bigint;
alter table los_kfs add column kfs_local_doc_id bigint;

insert into mst_lookup (type, code, description, sort_order) values
 ('DOCUMENT_TYPE', 'DP_NOTE',             'Demand promissory note (system generated)', 54),
 ('DOCUMENT_TYPE', 'SCHEDULE_OF_CHARGES', 'Schedule of charges (system generated)', 55),
 ('DOCUMENT_TYPE', 'KFS_LOCAL',           'Key Fact Statement in the customer''s language (system generated)', 56),
 ('DOCUMENT_TYPE', 'ESIGN_PACK',          'Agreement + DP note + schedule of charges sent for eSign', 57)
on conflict do nothing;

insert into cfg_legal_clause (document_type, language, clause_no, title, body) values
 ('LOAN_AGREEMENT', 'en', 7, 'Events of default',
  'PLACEHOLDER - the bank''s legal team must replace this text. Any of these is an event of default: non-payment of an instalment on its due date, a false statement in the application, insolvency of the Borrower, or use of the loan for a purpose other than the sanctioned purpose.'),
 ('LOAN_AGREEMENT', 'en', 8, 'Consequences of default',
  'PLACEHOLDER - On an event of default the Lender may, after written notice, recall the loan, levy penal charges as per the schedule of charges (not capitalised) and report the account to credit information companies.'),
 ('LOAN_AGREEMENT', 'en', 9, 'Prepayment and foreclosure',
  'PLACEHOLDER - The Borrower may prepay or foreclose the loan at any time on payment of the charges, if any, shown in the schedule of charges. No foreclosure charge applies to floating-rate loans to individuals.'),
 ('LOAN_AGREEMENT', 'en', 10, 'Set-off and lien',
  'PLACEHOLDER - The Lender may set off overdue amounts against deposits of the Borrower with the Lender after giving notice.'),
 ('LOAN_AGREEMENT', 'en', 11, 'Assignment',
  'PLACEHOLDER - The Lender may assign or securitise the loan with notice to the Borrower. The Borrower may not assign its obligations.'),
 ('LOAN_AGREEMENT', 'en', 12, 'Governing law and jurisdiction',
  'PLACEHOLDER - This agreement is governed by the laws of India. Courts at the place of the sanctioning branch have jurisdiction.'),
 ('DP_NOTE', 'en', 1, 'Promise to pay',
  'PLACEHOLDER - On demand, I/We promise to pay the Lender or order the principal sum stated above together with interest at the stated rate per annum with monthly rests, for value received.'),
 ('DP_NOTE', 'en', 2, 'Waiver of presentment',
  'PLACEHOLDER - I/We waive presentment, demand and notice of dishonour of this note.');

insert into sec_permission (id, code, description) values
 (148, 'LOS_LANGUAGE:SET',     'Set the customer''s language for documents and SMS (English / Hindi)'),
 (149, 'ADMIN_LEGAL:VIEW',     'View the bank''s legal clauses (agreement, DP note)'),
 (150, 'ADMIN_LEGAL:UPDATE',   'Request changes to the bank''s legal clauses (maker-checker)');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('BRANCH_OFFICER','LOS_LANGUAGE:SET'), ('BC_AGENT','LOS_LANGUAGE:SET'), ('CREDIT_ANALYST','LOS_LANGUAGE:SET'),
  ('ADMIN','ADMIN_LEGAL:VIEW'), ('ADMIN','ADMIN_LEGAL:UPDATE'), ('AUDITOR','ADMIN_LEGAL:VIEW')
) on conflict do nothing;

-- Not task 36: index missing from V202612181600 (month-end jobs) - LookupIndexIntegrationTest requires it.
create index if not exists ix_rpt_regulatory_return_run_request on rpt_regulatory_return_run (request_id);
