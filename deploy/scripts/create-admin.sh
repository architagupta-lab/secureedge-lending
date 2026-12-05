#!/usr/bin/env bash
# Creates the first administrator (and the Head Office branch if none exists) on a fresh install.
# The admin must change the generated password at first login.
# Usage: scripts/create-admin.sh <username> "<Full Name>" [HO_CODE] ["Head Office Name"]
# shellcheck source=deploy/scripts/common.sh
source "$(dirname "$0")/common.sh"
require_env
USERNAME=${1:?Usage: $0 <username> "<Full Name>" [HO_CODE] ["Head Office Name"]}
FULLNAME=${2:?Full name required}
HO_CODE=${3:-HO001}
HO_NAME=${4:-Head Office}
[[ "$USERNAME" =~ ^[a-zA-Z0-9._-]{3,50}$ ]] || die "Invalid username"
TEMP_PW="Se@$(openssl rand -base64 18 | tr -d '/+=' | cut -c1-14)9"

compose exec -T db psql -U postgres -d lending -v ON_ERROR_STOP=1 \
  -v username="$USERNAME" -v fullname="$FULLNAME" -v ho_code="$HO_CODE" -v ho_name="$HO_NAME" -v pw="$TEMP_PW" <<'SQL'
insert into mst_branch (code, name, type)
select :'ho_code', :'ho_name', 'HO' where not exists (select 1 from mst_branch where type = 'HO');

insert into sec_user (username, full_name, branch_id, status, password_hash, password_changed_at, must_change_password)
select lower(:'username'), :'fullname', (select id from mst_branch where type = 'HO' order by id limit 1), 'ACTIVE',
       crypt(:'pw', gen_salt('bf', 12)), now(), true
where not exists (select 1 from sec_user where lower(username) = lower(:'username'));

insert into sec_user_role (user_id, role_id)
select u.id, r.id from sec_user u, sec_role r
where lower(u.username) = lower(:'username') and r.code = 'ADMIN'
on conflict do nothing;

insert into aud_audit_log (id, entity_type, entity_id, action, new_value, username, at)
select nextval('aud_audit_log_seq'), 'SEC_USER', u.id, 'BOOTSTRAP_ADMIN',
       jsonb_build_object('username', u.username), 'deploy-script', now()
from sec_user u where lower(u.username) = lower(:'username');
SQL
echo
info "Administrator '$USERNAME' ready."
echo "   Temporary password: $TEMP_PW"
echo "   Sign in at https://$DOMAIN - you will be asked to set a new password."
