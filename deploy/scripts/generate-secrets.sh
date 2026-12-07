#!/usr/bin/env bash
# Creates deploy/.env from .env.example with strong random secrets. Refuses to overwrite.
# Usage: scripts/generate-secrets.sh <domain> <letsencrypt-email>
set -euo pipefail
DIR="$(cd "$(dirname "$0")/.." && pwd)"
[[ $# -eq 2 ]] || { echo "Usage: $0 <domain> <letsencrypt-email>" >&2; exit 1; }
[[ ! -e "$DIR/.env" ]] || { echo "deploy/.env already exists - not overwriting (secrets would be lost)." >&2; exit 1; }
command -v openssl >/dev/null || { echo "openssl is required" >&2; exit 1; }

pw()  { openssl rand -base64 36 | tr -d '/+=\n' | cut -c1-32; }
key() { openssl rand -base64 32; }

umask 077
sed -e "s|^DOMAIN=.*|DOMAIN=$1|" \
    -e "s|^LETSENCRYPT_EMAIL=.*|LETSENCRYPT_EMAIL=$2|" \
    -e "s|^POSTGRES_SUPERUSER_PASSWORD=.*|POSTGRES_SUPERUSER_PASSWORD=$(pw)|" \
    -e "s|^LENDING_OWNER_PASSWORD=.*|LENDING_OWNER_PASSWORD=$(pw)|" \
    -e "s|^LENDING_APP_PASSWORD=.*|LENDING_APP_PASSWORD=$(pw)|" \
    -e "s|^PII_ENCRYPTION_KEY=.*|PII_ENCRYPTION_KEY=$(key)|" \
    -e "s|^PII_HASH_KEY=.*|PII_HASH_KEY=$(key)|" \
    -e "s|^JWT_SECRET=.*|JWT_SECRET=$(openssl rand -base64 48 | tr -d '\n')|" \
    "$DIR/.env.example" > "$DIR/.env"
chmod 600 "$DIR/.env"
echo "Created $DIR/.env (mode 600)."
echo "IMPORTANT: copy PII_ENCRYPTION_KEY and PII_HASH_KEY to your secrets vault now."
echo "Without them, encrypted customer PII in backups cannot be read."
