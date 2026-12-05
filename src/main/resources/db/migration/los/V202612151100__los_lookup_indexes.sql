-- Indexes for lookup columns (EOD performance test; LookupIndexIntegrationTest).
create index if not exists ix_los_esign_application on los_esign (application_id);
create index if not exists ix_los_esign_document on los_esign (document_id);
create index if not exists ix_los_kfs_sanction on los_kfs (sanction_id);
create index if not exists ix_los_mandate_application on los_mandate (application_id);
create index if not exists ix_los_sanction_condition_sanction on los_sanction_condition (sanction_id);
