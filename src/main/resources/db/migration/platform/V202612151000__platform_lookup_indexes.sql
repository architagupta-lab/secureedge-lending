-- Indexes for lookup columns (found by the EOD performance test at 1 lakh loans; guarded by LookupIndexIntegrationTest).
create index if not exists ix_bat_job_error_run on bat_job_error (job_run_id);
create index if not exists ix_doc_document_owner on doc_document (owner_id, owner_type);
create index if not exists ix_doc_document_party on doc_document (party_id);
create index if not exists ix_rpt_report_request_document on rpt_report_request (document_id);
