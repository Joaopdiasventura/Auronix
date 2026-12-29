#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
SERVER_ROOT="$(cd -- "$SCRIPT_DIR/.." && pwd)"
REPO_ROOT="$(cd -- "$SERVER_ROOT/.." && pwd)"
INCLUDE_KIND=false
SKIP_COMPOSE=false
for arg in "$@"; do
  case "$arg" in
    --include-kind) INCLUDE_KIND=true ;;
    --skip-compose) SKIP_COMPOSE=true ;;
    -h|--help) printf 'Usage: validate-all.sh [--include-kind] [--skip-compose]\n'; exit 0 ;;
    *) printf 'error: unknown option: %s\n' "$arg" >&2; exit 2 ;;
  esac
done

for tool in git docker python3 curl terraform kubectl java; do
  command -v "$tool" >/dev/null 2>&1 || { printf 'error: required command not found: %s\n' "$tool" >&2; exit 127; }
done
if [[ "$INCLUDE_KIND" == true ]] && ! command -v kind >/dev/null 2>&1; then
  printf 'error: --include-kind requires kind on PATH\n' >&2
  exit 127
fi
cd "$REPO_ROOT"
git diff --check
(
  cd "$SERVER_ROOT"
  ./mvnw -q test
  ./mvnw -q package -DskipTests
)
docker compose config --quiet
if [[ "$SKIP_COMPOSE" != true ]]; then bash "$SCRIPT_DIR/validate-local.sh"; fi
bash "$SCRIPT_DIR/validate-testcontainers.sh" --verify-existing
docker build -t auronix-server:validation "$SERVER_ROOT"
docker build -t auronix-client:validation "$REPO_ROOT/client"
bash "$REPO_ROOT/client/scripts/validate-api-configs.sh"
bash "$SCRIPT_DIR/validate-k8s-offline.sh"
bash "$SCRIPT_DIR/validate-terraform.sh"
if [[ "$INCLUDE_KIND" == true ]]; then bash "$SCRIPT_DIR/validate-k8s-kind.sh"; fi
printf 'All requested local validations passed.\n'
