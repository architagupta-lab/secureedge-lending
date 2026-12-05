#!/usr/bin/env bash
# Backup of the database (pg_dump custom format) AND the encrypted document store, taken together
# so a restore is consistent. Optional GPG encryption. Old backups pruned.
# Documents are already AES-encrypted with PII_ENCRYPTION_KEY: keep that key in the vault.
# Usage: scripts/backup-db.sh [label]
# Cron (daily 01:30):  30 1 * * * /opt/secureedge-lending/deploy/scripts/backup-db.sh >> /var/log/lending-backup.log 2>&1
# Copy backups OFF the server (bank backup system / object storage) - a backup on the same disk is not a backup.
# shellcheck source=deploy/scripts/common.sh
source "$(dirname "$0")/common.sh"
require_env
DIR="${BACKUP_DIR:-/var/backups/secureedge-lending}"
KEEP="${BACKUP_RETENTION_DAYS:-14}"
LABEL="${1:-daily}"
mkdir -p "$DIR"; chmod 700 "$DIR"
FILE="$DIR/lending-$(date -u +%Y%m%dT%H%M%SZ)-$LABEL.dump"

info "Dumping database to $FILE"
compose exec -T db pg_dump -U postgres -d lending -Fc --no-owner > "$FILE"
[[ -s "$FILE" ]] || die "Backup file is empty"

DOCS="${FILE%.dump}-documents.tar.gz"
info "Archiving document store to $DOCS"
compose exec -T api tar czf - -C /var/lib/secureedge/documents . > "$DOCS"
[[ -s "$DOCS" ]] || die "Document archive is empty"

for f in "$FILE" "$DOCS"; do
  if [[ -n "${BACKUP_GPG_RECIPIENT:-}" ]]; then
    gpg --batch --yes --encrypt --recipient "$BACKUP_GPG_RECIPIENT" --output "$f.gpg" "$f"
    rm -f "$f"; f="$f.gpg"
  fi
  chmod 600 "$f"
  sha256sum "$f" > "$f.sha256"
done
[[ -n "${BACKUP_GPG_RECIPIENT:-}" ]] && FILE="$FILE.gpg"
find "$DIR" -name 'lending-*' -mtime +"$KEEP" -delete
info "Backup complete: $FILE ($(du -h "$FILE" | cut -f1))"
