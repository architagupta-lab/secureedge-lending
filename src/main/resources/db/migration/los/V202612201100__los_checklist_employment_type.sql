-- Document checklist by employment type (e.g. ITR only for self-employed, salary slip only for salaried).
-- employment_type null = every applicant (as before). A row for the applicant's employment type overrides the general row
-- of the same product scope, role and document type.
alter table cfg_document_checklist add column employment_type varchar(20);

alter table cfg_document_checklist drop constraint if exists cfg_document_checklist_product_code_applicant_role_doc_type_key;
alter table cfg_document_checklist add constraint uq_cfg_document_checklist
    unique nulls not distinct (product_code, applicant_role, doc_type, employment_type);
-- No rows are added here: the bank's policy (e.g. ITR mandatory only for SELF_EMPLOYED) is set through
-- PUT /api/v1/admin/products/{id}/checklist/{role}/{docType}?employmentType=SELF_EMPLOYED (maker-checker).
