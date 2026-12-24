#!/usr/bin/env bash
# Uploads every file in samples/ as the demo admin and waits until each one is searchable.
# Works in Git Bash on Windows too.
set -euo pipefail
token=$("$(dirname "$0")/token.sh" admin)
cd "$(dirname "$0")/../samples"
base="${INGESTION_URL:-http://localhost:8081}"

api() { curl -fsS -H "Authorization: Bearer $token" "$@"; }

for file in *; do
  id=$(api -F "file=@$file" "$base/api/documents" | sed -E 's/.*"id":"([^"]+)".*/\1/')
  for _ in $(seq 60); do
    status=$(api "$base/api/documents/$id" | sed -E 's/.*"status":"([^"]+)".*/\1/')
    [ "$status" = PENDING ] || break
    sleep 0.5
  done
  printf '%-8s %s  %s\n' "$status" "$id" "$file"
done
