-- doc_document (Blueprint 8.1) + document type master + LOS document permissions.
create table doc_document (
    id              bigint generated always as identity primary key,
    owner_type      varchar(30)  not null,
    owner_id        bigint       not null,
    party_id        bigint,
    doc_type        varchar(30)  not null,
    file_name       varchar(120) not null,
    content_type    varchar(50)  not null,
    size_bytes      bigint       not null check (size_bytes > 0),
    storage_key     varchar(100) not null unique,
    sha256          varchar(64)  not null,
    scan_engine     varchar(20)  not null,
    status          varchar(10)  not null check (status in ('UPLOADED','VERIFIED','REJECTED')),
    uploaded_by     bigint,
    reviewed_by     bigint,
    reviewed_at     timestamptz,
    review_remarks  varchar(500),
    created_at      timestamptz  not null default now(),
    created_by      bigint,
    updated_at      timestamptz,
    updated_by      bigint,
    version         bigint       not null default 0
);
create index ix_doc_document_owner on doc_document (owner_type, owner_id);

insert into mst_lookup (type, code, description, sort_order) values
 ('DOCUMENT_TYPE', 'PAN_CARD',          'PAN card', 1),
 ('DOCUMENT_TYPE', 'AADHAAR_MASKED',    'Aadhaar (masked - first 8 digits hidden)', 2),
 ('DOCUMENT_TYPE', 'ADDRESS_PROOF',     'Address proof', 3),
 ('DOCUMENT_TYPE', 'PHOTO',             'Photograph', 4),
 ('DOCUMENT_TYPE', 'SALARY_SLIP',       'Salary slips (last 3 months)', 5),
 ('DOCUMENT_TYPE', 'FORM_16',           'Form 16', 6),
 ('DOCUMENT_TYPE', 'BANK_STATEMENT',    'Bank statement (last 6 months)', 7),
 ('DOCUMENT_TYPE', 'ITR',               'Income tax returns (2 years)', 8),
 ('DOCUMENT_TYPE', 'BUSINESS_PROOF',    'Business registration / GST certificate', 9),
 ('DOCUMENT_TYPE', 'PROPERTY_DOCUMENT', 'Property papers (title, sale deed)', 10),
 ('DOCUMENT_TYPE', 'OTHER',             'Other supporting document', 99);

insert into sec_permission (id, code, description) values
 (40, 'LOS_DOC:UPLOAD',   'Upload application documents'),
 (41, 'LOS_DOC:VERIFY',   'Verify / reject documents uploaded by someone else'),
 (42, 'LOS_DOC:COMPLETE', 'Send an application with all mandatory documents to credit assessment');
insert into sec_role_permission (role_id, permission_id)
select r.id, p.id from sec_role r join sec_permission p on (r.code, p.code) in (
  ('BRANCH_OFFICER','LOS_DOC:UPLOAD'), ('BRANCH_OFFICER','LOS_DOC:VERIFY'), ('BRANCH_OFFICER','LOS_DOC:COMPLETE'),
  ('BC_AGENT','LOS_DOC:UPLOAD'),
  ('CREDIT_ANALYST','LOS_DOC:UPLOAD'), ('CREDIT_ANALYST','LOS_DOC:VERIFY'), ('CREDIT_ANALYST','LOS_DOC:COMPLETE')
);
