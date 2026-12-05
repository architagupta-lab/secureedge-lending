#!/usr/bin/env bash
# First-time TLS setup with Let's Encrypt (HTTP-01 challenge).
# Prerequisites: DNS A record for $DOMAIN points to this server; ports 80/443 open.
# Usage: scripts/init-ssl.sh [--staging]
#
# Using a certificate issued by the bank's CA instead? Skip this script and copy
#   fullchain.pem and privkey.pem into the "certs" volume at live/$DOMAIN/ (see docs/DEPLOYMENT.md).
# shellcheck source=deploy/scripts/common.sh
source "$(dirname "$0")/common.sh"
require_env
STAGING_ARG=()
[[ "${1:-}" == "--staging" ]] && STAGING_ARG=(--staging)
[[ -n "${LETSENCRYPT_EMAIL:-}" ]] || die "Set LETSENCRYPT_EMAIL in deploy/.env"

LIVE="/etc/letsencrypt/live/$DOMAIN"
if compose run --rm --entrypoint sh certbot -c "test -f $LIVE/fullchain.pem && ! test -f $LIVE/.dummy"; then
  info "Certificate for $DOMAIN already exists - nothing to do (renewal is automatic)."
  exit 0
fi

info "Creating temporary self-signed certificate so nginx can start"
compose run --rm --entrypoint sh certbot -c "mkdir -p $LIVE && \
  openssl req -x509 -nodes -newkey rsa:2048 -days 1 -subj /CN=localhost \
  -keyout $LIVE/privkey.pem -out $LIVE/fullchain.pem && touch $LIVE/.dummy"

info "Starting proxy"
compose up -d proxy
sleep 5

info "Removing temporary certificate"
compose run --rm --entrypoint sh certbot -c "rm -rf /etc/letsencrypt/live/$DOMAIN /etc/letsencrypt/archive/$DOMAIN /etc/letsencrypt/renewal/$DOMAIN.conf"

info "Requesting Let's Encrypt certificate for $DOMAIN"
compose run --rm --entrypoint certbot certbot certonly --webroot -w /var/www/certbot \
  "${STAGING_ARG[@]}" --email "$LETSENCRYPT_EMAIL" --agree-tos --no-eff-email \
  --rsa-key-size 4096 -d "$DOMAIN"

info "Reloading proxy with the real certificate"
compose exec proxy nginx -s reload
compose up -d certbot
info "TLS ready: https://$DOMAIN"
