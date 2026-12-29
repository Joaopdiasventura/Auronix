#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd -- "$SCRIPT_DIR/../.." && pwd)"
cd "$REPO_ROOT"

for command_name in curl docker; do
  command -v "$command_name" >/dev/null 2>&1 || {
    printf 'error: %s is required for local smoke validation\n' "$command_name" >&2
    exit 127
  }
done
docker compose version >/dev/null

http_ok() {
  local uri="$1" name="$2"
  curl --fail --silent --show-error --max-time 10 "$uri" >/dev/null
  printf '%s ok\n' "$name"
}
container_check() {
  local service="$1" name="$2"
  shift 2
  docker compose exec -T "$service" "$@" >/dev/null
  printf '%s ok\n' "$name"
}

http_ok "http://localhost:${AURONIX_SERVER_PORT:-8080}/actuator/health" "application health"
http_ok "http://localhost:${AURONIX_SERVER_PORT:-8080}/actuator/health/liveness" "application liveness"
http_ok "http://localhost:${AURONIX_SERVER_PORT:-8080}/actuator/health/readiness" "application readiness"
http_ok "http://localhost:${AURONIX_CLIENT_PORT:-4200}/healthz" "client health"
http_ok "http://localhost:${AURONIX_CLIENT_PORT:-4200}/api/actuator/health/readiness" "client API proxy"
container_check db "postgres readiness" sh -ec 'pg_isready -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
container_check queue "rabbitmq ping" rabbitmq-diagnostics -q ping
container_check queue "rabbitmq port connectivity" rabbitmq-diagnostics -q check_port_connectivity
container_check cache "redis ping" redis-cli ping
