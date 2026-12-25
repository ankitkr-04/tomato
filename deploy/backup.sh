#!/usr/bin/env bash
# Writes the whole database into one file and keeps the last 7. Runs every night, see setup-server.sh.
# Without the positions of riders, which are worthless after a minute.
# Restore: docs/runbooks/RUN-0004-deployment.md
set -euo pipefail
cd "$(dirname "$0")"

umask 077
mkdir -p backups
file=backups/tomato-$(date +%F-%H%M).dump
docker compose exec -T postgres pg_dump --username tomato --format custom --no-unlogged-table-data tomato >"$file.part"
# A file that is cut off in the middle must not look like a backup.
mv "$file.part" "$file"
find backups -name '*.dump' -mtime +6 -delete
find backups -name '*.part' -mmin +60 -delete
echo "$(date '+%F %T') $file $(stat --format %s "$file") bytes"
