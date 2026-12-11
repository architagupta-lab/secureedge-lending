#!/usr/bin/env bash
# Post-deployment checks against the public URL. Exit 0 = healthy.
# shellcheck source=deploy/scripts/common.sh
source "$(dirname "$0")/common.sh"
require_env
BASE="https://$DOMAIN"
fail=0
check() { if eval "$2"; then echo "  ok   $1"; else echo "  FAIL $1"; fail=1; fi; }

check "API healthy (inside container)" \
  "compose exec -T api sh -c 'curl -fs http://localhost:\${MANAGEMENT_SERVER_PORT:-8080}/actuator/health/readiness' | grep -q UP"
if compose ps -q proxy >/dev/null 2>&1 && [[ -n "$(compose ps -q proxy)" ]]; then
  check "HTTPS serves the web app"     "curl -fs --max-time 10 $BASE/ | grep -q '<div id=\"root\">'"
  check "HTTP redirects to HTTPS"      "curl -s -o /dev/null -w '%{http_code}' --max-time 10 http://$DOMAIN/ | grep -q 301"
  check "HSTS header present"          "curl -sI --max-time 10 $BASE/ | grep -qi strict-transport-security"
  check "API reachable, auth enforced" "curl -s --max-time 10 $BASE/api/v1/los/applications | grep -q COMMON-401"
  check "Public EMI endpoint works"    "curl -s --max-time 10 -X POST -H 'Content-Type: application/json' -d '{\"principal\":300000,\"annualRatePercent\":11.5,\"tenureMonths\":36}' $BASE/api/v1/los/emi-calculator | grep -q 9892.80"
  check "Actuator not public"          "curl -s -o /dev/null -w '%{http_code}' --max-time 10 $BASE/actuator/health | grep -q 404"
  check "Certificate valid > 7 days"   "echo | openssl s_client -connect $DOMAIN:443 -servername $DOMAIN 2>/dev/null | openssl x509 -noout -checkend 604800 >/dev/null"
fi
exit $fail
