#!/usr/bin/env bash
# End-to-end smoke test of Phase 0 + LOS application capture against a running instance
# seeded with dev data. Usage: scripts/smoke-test.sh [base_url]   (default http://localhost:8080)
# Exit code 0 = all checks passed. Safe to run after every deployment to dev.
set -uo pipefail
BASE="${1:-http://localhost:8080}/api/v1"
PASS=0; FAIL=0
PAN="S$(LC_ALL=C tr -dc '[:upper:]' </dev/urandom | head -c4)$(printf '%04d' $((RANDOM % 10000)))$(LC_ALL=C tr -dc '[:upper:]' </dev/urandom | head -c1)"
CO_PAN="C$(LC_ALL=C tr -dc '[:upper:]' </dev/urandom | head -c4)$(printf '%04d' $((RANDOM % 10000)))$(LC_ALL=C tr -dc '[:upper:]' </dev/urandom | head -c1)"

check() { # name expected actual
  if [[ "$3" == *"$2"* ]]; then PASS=$((PASS+1)); echo "  ok   $1"; else FAIL=$((FAIL+1)); echo "  FAIL $1 (expected '$2', got: ${3:0:220})"; fi
}
json() { python3 -c "import sys,json; d=json.load(sys.stdin); print(eval(sys.argv[1]))" "$1"; }
login() { curl -s -X POST "$BASE/auth/login" -H 'Content-Type: application/json' \
  -d "{\"username\":\"$1\",\"password\":\"${2:-Secure@123}\"}"; }
api() { local method=$1 path=$2 token=$3 body=${4:-}; 
  if [[ -n "$body" ]]; then curl -s -X "$method" "$BASE$path" -H "Authorization: Bearer $token" -H 'Content-Type: application/json' -d "$body";
  else curl -s -X "$method" "$BASE$path" -H "Authorization: Bearer $token"; fi; }

echo "== Auth"
MAKER=$(login maker | json "d['data']['accessToken']")
check "maker login returns token" "eyJ" "$MAKER"
check "wrong password rejected" "SEC-101" "$(login maker wrong)"
check "no token -> 401 envelope" "COMMON-401" "$(curl -s "$BASE/los/applications")"

echo "== Masters"
check "loan purposes" "MEDICAL" "$(api GET /masters/LOAN_PURPOSE "$MAKER")"
check "cancellation reasons" "CUST_NOT_INTERESTED" "$(api GET /masters/reason-CANCELLATION "$MAKER")"

echo "== Create draft"
BODY='{"channel":"BRANCH","productCode":"PL_SALARIED","branchCode":"PAT001","requestedAmount":300000.00,"tenureMonths":36,"purpose":"MEDICAL","primaryApplicant":{"name":"Ravi Kumar","dob":"1990-04-12","pan":"'$PAN'","mobile":"9876543210","email":"ravi@example.com","employmentType":"SALARIED","monthlyIncome":55000.00}}'
CREATED=$(api POST /los/applications "$MAKER" "$BODY")
check "draft created" '"status":"DRAFT"' "$CREATED"
check "application number format" "LOS/PAT001/" "$CREATED"
ID=$(echo "$CREATED" | json "d['data']['applicationId']")
check "duplicate PAN+product blocked" "LOS-104" "$(api POST /los/applications "$MAKER" "$BODY")"
check "amount above product max" "LOS-102" "$(api POST /los/applications "$MAKER" "${BODY/300000.00/9000000.00}")"
check "bean validation errors listed" "COMMON-400" "$(api POST /los/applications "$MAKER" "${BODY/$PAN/bad}")"
check "other branch not allowed" "SEC-403" "$(api POST /los/applications "$MAKER" "${BODY/PAT001/DEL001}")"

echo "== Edit draft"
check "add co-applicant" "applicantId" "$(api POST /los/applications/"$ID"/applicants "$MAKER" '{"role":"CO_APPLICANT","relationship":"SPOUSE","incomeConsidered":true,"person":{"name":"Priya Kumar","dob":"1992-06-01","pan":"'"$CO_PAN"'","mobile":"9876500000","employmentType":"SALARIED","monthlyIncome":40000}}')"
UPD=$(api PUT /los/applications/"$ID" "$MAKER" '{"productCode":"PL_SALARIED","requestedAmount":350000,"tenureMonths":48,"purpose":"MEDICAL","employmentType":"SALARIED","employer":"TCS","monthlyIncome":60000}')
check "draft auto-save" '"requestedAmount":350000' "$UPD"
check "indicative EMI computed" '"indicativeEmi":9131' "$UPD"
check "PAN masked in response" "XXXXXX" "$UPD"

echo "== Submit"
SUB=$(api POST /los/applications/"$ID"/submit "$MAKER")
check "status KYC_PENDING" '"status":"KYC_PENDING"' "$SUB"
check "history has SUBMIT" '"action":"SUBMIT"' "$SUB"
check "cannot edit after submit" "LOS-110" "$(api PUT /los/applications/"$ID" "$MAKER" '{"productCode":"PL_SALARIED","requestedAmount":350000,"tenureMonths":48,"purpose":"MEDICAL"}')"

echo "== Data scope"
MAKER2=$(login maker2 | json "d['data']['accessToken']")
check "Delhi maker cannot see Patna case" "LOS-404" "$(api GET /los/applications/"$ID" "$MAKER2")"
ANALYST=$(login analyst | json "d['data']['accessToken']")
check "Bihar RO analyst sees it" "$PAN" "$(api GET /los/applications/"$ID" "$ANALYST" | sed "s/XXXXXX/$PAN/")"
check "analyst cannot create (403)" "COMMON-403" "$(api POST /los/applications "$ANALYST" "$BODY")"

echo "== Cancel + audit"
check "cancel needs valid reason" "LOS-107" "$(api POST /los/applications/"$ID"/cancel "$MAKER" '{"reasonCode":"NOPE"}')"
check "cancel" '"status":"CANCELLED"' "$(api POST /los/applications/"$ID"/cancel "$MAKER" '{"reasonCode":"CUST_NOT_INTERESTED","remarks":"Customer withdrew"}')"
AUDITOR=$(login auditor | json "d['data']['accessToken']")
AUD=$(api GET "/audit?entityType=LOS_APPLICATION&entityId=$ID" "$AUDITOR")
for a in CREATE ADD_APPLICANT UPDATE_DRAFT SUBMIT CANCEL; do check "audit has $a" "\"action\":\"$a\"" "$AUD"; done

echo "== Public EMI calculator"
check "EMI 3L @11.5% 36m" '"emi":9892.80' "$(curl -s -X POST "$BASE/los/emi-calculator" -H 'Content-Type: application/json' -d '{"principal":300000,"annualRatePercent":11.5,"tenureMonths":36}')"

echo
echo "Passed: $PASS  Failed: $FAIL"
[[ $FAIL -eq 0 ]]
