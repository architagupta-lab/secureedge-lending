#!/usr/bin/env bash
# Builds and (re)deploys the stack, waiting for each tier to become healthy.
# Usage: scripts/deploy.sh [version]      e.g. scripts/deploy.sh 0.1.0
#
# Flyway migrations run automatically when the API starts (as lending_owner).
# Migrations must be backward compatible so a rollback can run the previous image
# (add columns first, drop them in a later release - Blueprint 14.4).
# shellcheck source=deploy/scripts/common.sh
source "$(dirname "$0")/common.sh"
require_env
export APP_VERSION="${1:-${APP_VERSION:-latest}}"

command -v docker >/dev/null || die "Docker is not installed (run scripts/server-setup.sh)"
[[ -d "$DEPLOY_DIR/${WEB_SRC:-../../secureedge-lending-web}" ]] || die "Frontend source not found at WEB_SRC=$WEB_SRC"

info "Building images (version $APP_VERSION)"
compose build api web

info "Backing up database before deploy (if it exists)"
if [[ -n "$(compose ps -q db 2>/dev/null)" ]]; then "$(dirname "$0")/backup-db.sh" pre-deploy; fi

info "Starting database";  compose up -d db;  wait_healthy db 120
info "Starting API";       compose up -d api; wait_healthy api 300
info "Starting web";       compose up -d web; wait_healthy web 60

if compose run --rm --entrypoint sh certbot -c "test -f /etc/letsencrypt/live/$DOMAIN/fullchain.pem"; then
  info "Starting proxy + certificate renewal"; compose up -d proxy certbot
  compose exec proxy nginx -s reload >/dev/null 2>&1 || true
else
  warn "No TLS certificate yet. Run scripts/init-ssl.sh, then re-run this script."
fi

info "Status"; compose ps
"$(dirname "$0")/verify.sh" || die "Post-deploy verification failed"
echo "$APP_VERSION" > "$DEPLOY_DIR/.last-deployed-version"
info "Deployed $APP_VERSION"
