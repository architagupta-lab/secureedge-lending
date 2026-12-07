#!/bin/sh
# Runs once, when the database volume is first created (postgres image init hook).
# lending_owner: owns the schema and runs Flyway migrations.
# lending_app:   used by the application; DML only (grants maintained by the
#                Flyway afterMigrate callback, which also makes audit tables append-only).
set -eu
psql -v ON_ERROR_STOP=1 --username postgres \
  -v owner_pw="$LENDING_OWNER_PASSWORD" -v app_pw="$LENDING_APP_PASSWORD" <<'SQL'
create role lending_owner login password :'owner_pw';
create role lending_app login password :'app_pw';
create database lending owner lending_owner;
SQL
psql -v ON_ERROR_STOP=1 --username postgres --dbname lending <<'SQL'
revoke all on database lending from public;
grant connect on database lending to lending_app;
revoke create on schema public from public;
-- used by scripts/create-admin.sh to hash the bootstrap password
create extension if not exists pgcrypto;
SQL
