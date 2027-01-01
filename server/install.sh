#!/usr/bin/env bash
# Installs or updates the Tiles Bot server. Safe to run again: accounts and the key are kept.
set -euo pipefail
cd "$(dirname "$0")"
DOMAIN="${DOMAIN:-t-bot.shop}"
CADDYFILE="${CADDYFILE:-/etc/caddy/Caddyfile}"

command -v docker >/dev/null || { echo "Docker is not installed."; exit 1; }
if [ ! -f .env ]; then
  (umask 077; echo "UPLOAD_KEY=$(openssl rand -hex 32)" > .env)
fi
docker compose up -d --build
for i in $(seq 1 30); do curl -fs http://127.0.0.1:3090/health >/dev/null && break; sleep 1; done
curl -fs http://127.0.0.1:3090/health >/dev/null || { echo "The server did not start. See: docker compose logs"; exit 1; }
echo "Server is running."

if [ -f "$CADDYFILE" ] && command -v caddy >/dev/null; then
  if ! grep -qF "$DOMAIN" "$CADDYFILE"; then
    BACKUP="$CADDYFILE.before-tbot.$(date +%s)"
    cp "$CADDYFILE" "$BACKUP"
    printf '\n%s {\n\tencode gzip\n\treverse_proxy 127.0.0.1:3090\n}\n' "$DOMAIN" >> "$CADDYFILE"
    if caddy validate --config "$CADDYFILE" --adapter caddyfile >/dev/null 2>&1; then
      systemctl reload caddy && echo "Added $DOMAIN to Caddy."
    else
      cp "$BACKUP" "$CADDYFILE"; echo "Caddy did not accept the change, so it was put back. Add $DOMAIN by hand."
    fi
  fi
else
  echo "Caddy was not found here. Point $DOMAIN to 127.0.0.1:3090 in your web server."
fi

if [ "${1:-}" != "--no-admin" ] && ! docker compose exec -T tbot python -c "
import sqlite3,sys
sys.exit(0 if sqlite3.connect('/data/tbot.db').execute(\"SELECT 1 FROM users WHERE role='admin'\").fetchone() else 1)"; then
  read -rp "Choose your admin name: " ADMIN
  docker compose exec tbot python server.py admin "$ADMIN"
fi

echo
echo "Admin page:  https://$DOMAIN/admin"
echo "GitHub secret SERVER_UPLOAD_KEY: run   grep UPLOAD_KEY $(pwd)/.env"
