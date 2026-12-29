#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
SERVER_ROOT="$(cd -- "$SCRIPT_DIR/.." && pwd)"
REPO_ROOT="$(cd -- "$SERVER_ROOT/.." && pwd)"
cd "$REPO_ROOT"

for tool in docker curl java; do
  command -v "$tool" >/dev/null 2>&1 || { printf 'error: %s is required for local validation\n' "$tool" >&2; exit 127; }
done
docker compose version >/dev/null

wait_healthy() {
  local service="$1" timeout="$2" deadline=$((SECONDS + timeout)) container status
  while ((SECONDS < deadline)); do
    container="$(docker compose ps -q "$service")"
    if [[ -n "$container" ]]; then
      status="$(docker inspect --format '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$container" 2>/dev/null || true)"
      if [[ "$status" == healthy || ( "$service" == server && "$status" == running ) ]]; then
        printf '%s healthy\n' "$service"
        return 0
      fi
    fi
    sleep 5
  done
  docker compose ps >&2
  printf 'error: %s did not become healthy within %ss\n' "$service" "$timeout" >&2
  return 1
}

docker version
docker compose version
docker compose config --quiet
docker compose up -d --build --wait
docker compose ps
for service in db queue cache; do wait_healthy "$service" 180; done
wait_healthy server 240
wait_healthy client 120
bash "$SCRIPT_DIR/smoke-local.sh"
(
  cd "$SERVER_ROOT"
  ./mvnw -q test
  ./mvnw -q package -DskipTests
)
