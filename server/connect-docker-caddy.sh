#!/bin/bash
# Serves t-bot.shop through a Caddy that runs in Docker. Safe to run again.
set -eu
C=${1:-hvac-caddy}
NET=$(docker inspect "$C" --format '{{range $n, $x := .NetworkSettings.Networks}}{{println $n}}{{end}}' | grep -v '^$' | head -1)
F=$(docker inspect "$C" --format '{{range .Mounts}}{{println .Source .Destination}}{{end}}' | awk '$2=="/etc/caddy/Caddyfile"{print $1} $2=="/etc/caddy"{print $1"/Caddyfile"}' | head -1)
echo "Network: $NET   Caddyfile: $F"
[ -f "$F" ] && [ "$NET" != bridge ] || { echo "STOP: different setup, nothing was changed."; exit 1; }
cat > docker-compose.override.yml <<E
services:
  tbot:
    networks: [default, web]
networks:
  web:
    external: true
    name: $NET
E
docker compose up -d --build
for i in $(seq 1 30); do docker exec "$C" wget -qO- http://tbot:3090/health && break; sleep 1; done
docker exec "$C" wget -qO- http://tbot:3090/health >/dev/null || { echo "STOP: Caddy cannot reach tbot."; exit 1; }
if ! grep -qF t-bot.shop "$F"; then
  B="$F.before-tbot"; cp "$F" "$B"
  printf '\nt-bot.shop {\n\tencode gzip\n\treverse_proxy tbot:3090\n}\n' >> "$F"
  if ! docker exec "$C" grep -qF t-bot.shop /etc/caddy/Caddyfile || ! docker exec "$C" caddy validate --config /etc/caddy/Caddyfile >/dev/null 2>&1; then
    cat "$B" > "$F"; echo "STOP: Caddy did not accept it, so it was put back."; exit 1
  fi
fi
docker exec "$C" caddy reload --config /etc/caddy/Caddyfile
echo "DONE: t-bot.shop is connected."
