#!/usr/bin/env bash
# Daily PostgreSQL logical backup script for Docker Compose production deployment.
#
# Recommended crontab entry (runs daily at 03:15 UTC):
#   15 3 * * * cd /opt/deprem && ./scripts/backup-postgres.sh >> /var/log/deprem-pg-backup.log 2>&1
#
# Environment overrides:
#   COMPOSE_FILE   Path to docker-compose file (default: docker-compose.prod.yml)
#   POSTGRES_DB    Database name (default: depremdb)
#   POSTGRES_USER  Database user (default: deprem_app)
#   BACKUP_DIR     Output directory (default: ./backups/postgres)
#   RETENTION_DAYS Number of days to retain backups (default: 14)

set -euo pipefail
umask 077

COMPOSE_FILE="${COMPOSE_FILE:-docker-compose.prod.yml}"
POSTGRES_DB="${POSTGRES_DB:-depremdb}"
POSTGRES_USER="${POSTGRES_USER:-deprem_app}"
BACKUP_DIR="${BACKUP_DIR:-./backups/postgres}"
RETENTION_DAYS="${RETENTION_DAYS:-14}"

TIMESTAMP="$(date -u +%Y%m%dT%H%M%SZ)"
BACKUP_FILE="${BACKUP_DIR}/${POSTGRES_DB}-${TIMESTAMP}.sql.gz"
TMP_FILE="${BACKUP_FILE}.tmp"

mkdir -p "${BACKUP_DIR}"

cleanup() {
    rm -f "${TMP_FILE}"
}
trap cleanup EXIT

echo "[$(date -u +%FT%TZ)] Starting pg_dump for database '${POSTGRES_DB}'..."
docker compose -f "${COMPOSE_FILE}" exec -T postgres \
    pg_dump -U "${POSTGRES_USER}" -d "${POSTGRES_DB}" --no-owner --no-acl --clean --if-exists \
    | gzip -9 > "${TMP_FILE}"

# Verify gzip stream integrity before atomic publish
gzip -t "${TMP_FILE}"
mv -f "${TMP_FILE}" "${BACKUP_FILE}"

# Record SHA-256 checksum alongside backup
if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "${BACKUP_FILE}" > "${BACKUP_FILE}.sha256"
elif command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "${BACKUP_FILE}" > "${BACKUP_FILE}.sha256"
fi

echo "[$(date -u +%FT%TZ)] Backup completed and verified: ${BACKUP_FILE}"

# Prune expired backups and checksum files
find "${BACKUP_DIR}" -maxdepth 1 -type f \( -name "${POSTGRES_DB}-*.sql.gz" -o -name "${POSTGRES_DB}-*.sql.gz.sha256" \) \
    -mtime "+${RETENTION_DAYS}" -delete

echo "[$(date -u +%FT%TZ)] Retention cleanup complete (kept last ${RETENTION_DAYS} days)."
