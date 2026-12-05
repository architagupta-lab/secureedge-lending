#!/usr/bin/env bash
# Shared helpers for deploy scripts. Source it; do not run directly.
set -euo pipefail
DEPLOY_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
COMPOSE=(docker compose -f "$DEPLOY_DIR/docker-compose.prod.yml" --env-file "$DEPLOY_DIR/.env")

info() { printf '\033[1;34m==>\033[0m %s\n' "$*"; }
warn() { printf '\033[1;33m!!\033[0m %s\n' "$*" >&2; }
die()  { printf '\033[1;31mxx\033[0m %s\n' "$*" >&2; exit 1; }

require_env() {
  [[ -f "$DEPLOY_DIR/.env" ]] || die "deploy/.env missing. Run scripts/generate-secrets.sh first."
  set -a; # shellcheck disable=SC1091
  source "$DEPLOY_DIR/.env"; set +a
  local v
  for v in DOMAIN POSTGRES_SUPERUSER_PASSWORD LENDING_OWNER_PASSWORD LENDING_APP_PASSWORD \
           PII_ENCRYPTION_KEY PII_HASH_KEY JWT_SECRET; do
    [[ -n "${!v:-}" ]] || die "$v is empty in deploy/.env"
  done
  [[ "$DOMAIN" != "lending.example.com" ]] || die "Set DOMAIN in deploy/.env"
}

compose() { "${COMPOSE[@]}" "$@"; }

# wait_healthy <service> <timeout-seconds>
wait_healthy() {
  local svc=$1 timeout=${2:-180} waited=0 id status
  id=$(compose ps -q "$svc")
  [[ -n "$id" ]] || die "service $svc is not running"
  while :; do
    status=$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$id")
    [[ "$status" == "healthy" || "$status" == "running" && "$svc" == "proxy" ]] && return 0
    (( waited >= timeout )) && { compose logs --tail 80 "$svc"; die "$svc not healthy after ${timeout}s (status: $status)"; }
    sleep 5; waited=$((waited + 5))
  done
}
