#!/usr/bin/env bash
# Refreshes nginx/snippets/cloudflare-real-ip.conf from Cloudflare's official IP lists
# and reloads the Nginx container if configuration validation succeeds.
#
# Recommended weekly crontab entry (Sundays at 04:30 UTC):
#   30 4 * * 0 cd /opt/deprem && ./scripts/update-cloudflare-ips.sh >> /var/log/deprem-cf-ips.log 2>&1

set -euo pipefail

COMPOSE_FILE="${COMPOSE_FILE:-docker-compose.prod.yml}"
TARGET_FILE="${TARGET_FILE:-nginx/snippets/cloudflare-real-ip.conf}"
TMP_FILE="${TARGET_FILE}.tmp"

cleanup() {
    rm -f "${TMP_FILE}"
}
trap cleanup EXIT

IPV4_LIST="$(curl -fsSL --max-time 10 https://www.cloudflare.com/ips-v4)"
IPV6_LIST="$(curl -fsSL --max-time 10 https://www.cloudflare.com/ips-v6)"

if [ -z "${IPV4_LIST}" ] || [ -z "${IPV6_LIST}" ]; then
    echo "ERROR: Received empty Cloudflare IP list; aborting update." >&2
    exit 1
fi

{
    echo "# Cloudflare IP Ranges for Real-IP Restoration"
    echo "# Auto-updated at $(date -u +%FT%TZ) via scripts/update-cloudflare-ips.sh"
    while IFS= read -r cidr; do
        [ -z "${cidr}" ] && continue
        if [[ ! "${cidr}" =~ ^[0-9.]+/[0-9]+$ ]]; then
            echo "ERROR: Invalid IPv4 CIDR from Cloudflare: ${cidr}" >&2
            exit 1
        fi
        echo "set_real_ip_from ${cidr};"
    done <<< "${IPV4_LIST}"

    while IFS= read -r cidr; do
        [ -z "${cidr}" ] && continue
        if [[ ! "${cidr}" =~ ^[0-9a-fA-F:]+/[0-9]+$ ]]; then
            echo "ERROR: Invalid IPv6 CIDR from Cloudflare: ${cidr}" >&2
            exit 1
        fi
        echo "set_real_ip_from ${cidr};"
    done <<< "${IPV6_LIST}"

    echo "real_ip_header CF-Connecting-IP;"
} > "${TMP_FILE}"

mv -f "${TMP_FILE}" "${TARGET_FILE}"

if docker compose -f "${COMPOSE_FILE}" ps --status running --services 2>/dev/null | grep -qx "nginx"; then
    docker compose -f "${COMPOSE_FILE}" exec -T nginx nginx -t
    docker compose -f "${COMPOSE_FILE}" exec -T nginx nginx -s reload
    echo "[$(date -u +%FT%TZ)] Updated ${TARGET_FILE} and reloaded Nginx."
else
    echo "[$(date -u +%FT%TZ)] Updated ${TARGET_FILE} (Nginx container not currently running)."
fi
