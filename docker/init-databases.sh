#!/bin/bash
# One database and one login per service: neither can read the other's tables.
set -euo pipefail

psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" \
     -v ingestion_password="$INGESTION_DB_PASSWORD" -v search_password="$SEARCH_DB_PASSWORD" <<'SQL'
create role ingestion login password :'ingestion_password';
create role search login password :'search_password';
create database ingestion owner ingestion;
create database search owner search;
revoke connect on database ingestion from public;
revoke connect on database search from public;
\connect search
create extension vector;
SQL
