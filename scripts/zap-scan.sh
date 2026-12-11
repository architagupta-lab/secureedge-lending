#!/usr/bin/env bash
# OWASP ZAP API scan of a TEST / UAT server (Blueprint 14.4, task 46). Uses the OpenAPI document of the application
# (/v3/api-docs) and signs in first, so the authenticated endpoints are scanned too.
#
#   ZAP_TARGET_IS_TEST=yes scripts/zap-scan.sh https://uat.example.bank [username] [password]
#
# NEVER point this at production: the active scan creates and changes data and can lock accounts. The script refuses to run
# unless ZAP_TARGET_IS_TEST=yes is set. Needs Docker and curl. Report: zap-report/zap-report.html (+ .json).
# Exit code: 0 = no alert at WARN level or above, 1 = alerts found (see the report), 2 = could not run.
set -euo pipefail

BASE="${1:-}"
USER_NAME="${2:-maker}"
PASSWORD="${3:-${ZAP_SCAN_PASSWORD:-}}"
if [[ -z "$BASE" || -z "$PASSWORD" ]]; then
  echo "usage: ZAP_TARGET_IS_TEST=yes ZAP_SCAN_PASSWORD=... $0 <base-url> [username]   (or pass the password as the 3rd argument)" >&2
  exit 2
fi
if [[ "${ZAP_TARGET_IS_TEST:-}" != "yes" ]]; then
  echo "Refusing to scan: set ZAP_TARGET_IS_TEST=yes to confirm $BASE is a test/UAT server, not production." >&2
  exit 2
fi
command -v docker >/dev/null || { echo "docker is required" >&2; exit 2; }
BASE="${BASE%/}"

TOKEN=$(curl -fsS -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"username\":\"$USER_NAME\",\"password\":\"$PASSWORD\"}" | python3 -c "import sys,json; print(json.load(sys.stdin)['data']['accessToken'])")
[[ -n "$TOKEN" ]] || { echo "sign-in failed" >&2; exit 2; }

OUT="$(pwd)/zap-report"
mkdir -p "$OUT"
chmod 777 "$OUT"
# The token reaches the container through the environment (ZAP_AUTH_HEADER*), not the command line.
export ZAP_AUTH_HEADER_VALUE="Bearer $TOKEN"
set +e
docker run --rm -v "$OUT:/zap/wrk:rw" -e ZAP_AUTH_HEADER=Authorization -e ZAP_AUTH_HEADER_VALUE \
  -t ghcr.io/zaproxy/zaproxy:stable zap-api-scan.py \
  -t "$BASE/v3/api-docs" -f openapi -r zap-report.html -J zap-report.json
code=$?
set -e
echo "ZAP finished with exit code $code (0 = clean, 1 = warnings, 2 = failures); report in $OUT"
if [[ $code -eq 0 ]]; then
  exit 0
fi
exit 1
