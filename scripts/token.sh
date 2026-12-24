#!/usr/bin/env bash
# Prints an access token for one of the two demo users: ./scripts/token.sh admin|reader
set -euo pipefail
cd "$(dirname "$0")/.."
. ./.env

case "${1:-}" in
  admin) password=$DEMO_ADMIN_PASSWORD ;;
  reader) password=$DEMO_READER_PASSWORD ;;
  *) echo "Usage: $0 admin|reader" >&2; exit 2 ;;
esac

curl -fsS "${KEYCLOAK_URL:-http://localhost:${KEYCLOAK_PORT:-8180}}/realms/bilingual-search/protocol/openid-connect/token" \
  -d grant_type=password -d client_id=demo-cli -d "username=demo-$1" --data-urlencode "password=$password" |
  sed -E 's/.*"access_token":"([^"]+)".*/\1/'
