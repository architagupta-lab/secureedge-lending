-- =====================================================================
-- Flyway afterMigrate callback: runs after every migrate, idempotent.
--
-- In UAT/prod the schema is owned by "lending_owner" (runs Flyway) and the
-- application connects as "lending_app" (DML only). This script keeps the
-- app role's grants correct and makes audit tables append-only
-- (Blueprint 12.2: the DB user has no UPDATE/DELETE on audit tables) and the loan ledger + GL journal
-- append-only (Blueprint 5.4).
-- On a laptop where lending_app does not exist, it does nothing.
-- =====================================================================
do $$
begin
  if exists (select 1 from pg_roles where rolname = 'lending_app') then
    execute 'grant usage on schema ' || quote_ident(current_schema()) || ' to lending_app';
    execute 'grant select, insert, update, delete on all tables in schema ' || quote_ident(current_schema()) || ' to lending_app';
    execute 'grant usage, select on all sequences in schema ' || quote_ident(current_schema()) || ' to lending_app';
    -- append-only tables
    execute 'revoke update, delete, truncate on aud_audit_log, aud_login_log, aud_archive_run from lending_app';
    -- Blueprint 5.4: the loan ledger and GL journal are append-only too (corrections = reversal entries).
    execute 'revoke update, delete, truncate on lms_ledger_entry, acc_gl_entry from lending_app';
    -- GlPostingJob may only flag GL rows as sent to CBS; amounts and accounts stay immutable.
    execute 'grant update (posted_to_cbs, cbs_ref) on acc_gl_entry to lending_app';
    -- DPDP: proof of notice and consent is never deleted (withdrawal updates the row); breach register kept
    execute 'revoke delete, truncate on prv_notice_ack, prv_consent, prv_erasure, prv_breach, prv_breach_customer from lending_app';
    execute 'revoke truncate on int_api_log from lending_app';
    -- Flyway history belongs to the owner only
    execute 'revoke insert, update, delete on flyway_schema_history from lending_app';
  end if;
end
$$;
