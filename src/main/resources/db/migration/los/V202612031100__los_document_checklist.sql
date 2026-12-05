-- Document checklist (Blueprint 8.1 cfg_document_checklist). product_code null = all products.
-- Product rows ADD to the defaults; a product row for the same role + doc type overrides the default.
create table cfg_document_checklist (
    id              bigint      primary key,
    product_code    varchar(30),
    applicant_role  varchar(20) not null check (applicant_role in ('PRIMARY','CO_APPLICANT','GUARANTOR')),
    doc_type        varchar(30) not null,
    mandatory       boolean     not null,
    sort_order      int         not null default 0,
    active          boolean     not null default true,
    unique (product_code, applicant_role, doc_type)
);
insert into cfg_document_checklist (id, product_code, applicant_role, doc_type, mandatory, sort_order) values
 (1,  null, 'PRIMARY',      'PAN_CARD',          true,  1),
 (2,  null, 'PRIMARY',      'ADDRESS_PROOF',     true,  2),
 (3,  null, 'PRIMARY',      'BANK_STATEMENT',    true,  3),
 (4,  null, 'PRIMARY',      'PHOTO',             false, 4),
 (5,  null, 'CO_APPLICANT', 'PAN_CARD',          true,  1),
 (6,  null, 'CO_APPLICANT', 'ADDRESS_PROOF',     false, 2),
 (7,  null, 'GUARANTOR',    'PAN_CARD',          true,  1),
 (20, 'PL_SALARIED', 'PRIMARY', 'SALARY_SLIP',   true,  5),
 (21, 'PL_SALARIED', 'PRIMARY', 'FORM_16',       false, 6),
 (30, 'HL_STANDARD', 'PRIMARY', 'ITR',           true,  5),
 (31, 'HL_STANDARD', 'PRIMARY', 'PROPERTY_DOCUMENT', true, 6);
