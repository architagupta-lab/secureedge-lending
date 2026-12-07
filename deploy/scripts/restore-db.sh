#!/usr/bin/env bash
# Restores a backup made by backup-db.sh. DESTRUCTIVE: replaces the current database and, when the
# matching "-documents.tar.gz" archive exists next to the dump, the document store as well.
# Usage: scripts/restore-db.sh <backup-file.dump[.gpg]>
# shellcheck source=deploy/scripts/common.sh
source "$(dirname "$0")/common.sh"
require_env
FILE=${1:?Usage: $0 <backup-file>}
[[ -f "$FILE" ]] || die "No such file: $FILE"
[[ -f "$FILE.sha256" ]] && { sha256sum -c "$FILE.sha256" || die "Checksum mismatch"; }

read -r -p "This REPLACES the '$DOMAIN' database with $FILE. Type the domain to confirm: " answer
[[ "$answer" == "$DOMAIN" ]] || die "Aborted"

SRC="$FILE"
if [[ "$FILE" == *.gpg ]]; then SRC=$(mktemp); trap 'rm -f "$SRC"' EXIT; gpg --batch --decrypt "$FILE" > "$SRC"; fi

info "Stopping API"; compose stop api
info "Taking safety backup first"; "$(dirname "$0")/backup-db.sh" pre-restore
info "Restoring"
compose exec -T db psql -U postgres -v ON_ERROR_STOP=1 -c "drop database if exists lending with (force)" \
  -c "create database lending owner lending_owner"
compose exec -T db psql -U postgres -d lending -c "create extension if not exists pgcrypto"
compose exec -T db pg_restore -U postgres -d lending --no-owner --role=lending_owner < "$SRC"
info "Starting API (Flyway re-applies grants via afterMigrate)"
compose up -d api; wait_healthy api 300

BASE="${FILE%.gpg}"; DOCS="${BASE%.dump}-documents.tar.gz"
[[ -f "$DOCS.gpg" ]] && DOCS="$DOCS.gpg"
if [[ -f "$DOCS" ]]; then
  info "Restoring document store from $DOCS (adds/overwrites files; documents are never deleted)"
  if [[ "$DOCS" == *.gpg ]]; then
    gpg --batch --decrypt "$DOCS" | compose exec -T api tar xzf - -C /var/lib/secureedge/documents
  else
    compose exec -T api tar xzf - -C /var/lib/secureedge/documents < "$DOCS"
  fi
else
  warn "No document archive found next to the dump - documents not restored"
fi
info "Restore complete"
