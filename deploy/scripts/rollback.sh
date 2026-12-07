#!/usr/bin/env bash
# Re-runs a previously built image version (images are tagged with APP_VERSION).
# Usage: scripts/rollback.sh <version>
# The database is NOT rolled back. If a release's migration must be undone, restore a backup
# with scripts/restore-db.sh (taken automatically before every deploy).
# shellcheck source=deploy/scripts/common.sh
source "$(dirname "$0")/common.sh"
require_env
[[ $# -eq 1 ]] || die "Usage: $0 <version>   (available: $(docker images secureedge/lending-api --format '{{.Tag}}' | tr '\n' ' '))"
export APP_VERSION=$1
docker image inspect "secureedge/lending-api:$APP_VERSION" >/dev/null 2>&1 || die "Image version $APP_VERSION not found"
info "Rolling back to $APP_VERSION"
compose up -d --no-build api web
wait_healthy api 300
"$(dirname "$0")/verify.sh"
echo "$APP_VERSION" > "$DEPLOY_DIR/.last-deployed-version"
