-- Task 44 (Blueprint 12.2): the role of the acting user on every audit row, and a log of archive exports.

alter table aud_audit_log add column role varchar(100);

-- Existing rows: system actions have no user; for users, the roles they hold at migration time (history of earlier
-- role changes was not recorded, so this is the best available value); a user with no role left is UNKNOWN.
update aud_audit_log a set role = case
    when a.user_id is null then 'SYSTEM'
    else coalesce((select string_agg(r.code, ',' order by r.code)
                     from sec_user_role ur join sec_role r on r.id = ur.role_id
                    where ur.user_id = a.user_id), 'UNKNOWN')
    end;

alter table aud_audit_log alter column role set not null;
create index ix_aud_audit_log_role on aud_audit_log (role, at desc);

-- One row per archive file written by AuditArchiveService. Append-only (see afterMigrate.sql); to_id is the watermark.
create table aud_archive_run (
    id          bigint generated always as identity primary key,
    from_id     bigint       not null,
    to_id       bigint       not null,
    row_count   integer      not null,
    file_name   varchar(200) not null,
    sha256      char(64)     not null,
    created_at  timestamptz  not null
);
