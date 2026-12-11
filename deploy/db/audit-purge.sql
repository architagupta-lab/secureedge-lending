-- Blueprint 12.2 / task 44: remove audit rows that are past the retention period AND already archived.
-- The application database user cannot delete audit rows, so run this as the schema owner (lending_owner), e.g. once a year:
--   psql -U lending_owner -d <db> -v years=10 -f deploy/db/audit-purge.sql
-- Rows newer than <years> years, or not covered by an aud_archive_run entry, are never touched.
-- Before running: confirm the files in AUDIT_ARCHIVE_DIR are backed up and their .sha256 files still match.
select (:'years' ~ '^[0-9]+$' and :'years'::int >= 8) as years_ok \gset
\if :years_ok
  begin;
  select count(*) as rows_to_purge from aud_audit_log
   where at < now() - make_interval(years => :years) and id <= (select coalesce(max(to_id), 0) from aud_archive_run);
  delete from aud_audit_log
   where at < now() - make_interval(years => :years) and id <= (select coalesce(max(to_id), 0) from aud_archive_run);
  commit;
\else
  \echo 'Refused: pass -v years=N with N >= 8 (bank retention policy).'
\endif
