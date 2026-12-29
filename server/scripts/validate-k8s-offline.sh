#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
SERVER_ROOT="$(cd -- "$SCRIPT_DIR/.." && pwd)"
REPO_ROOT="$(cd -- "$SERVER_ROOT/.." && pwd)"
OUTPUT_DIR="$SERVER_ROOT/target/k8s"
K8S_ROOT="$REPO_ROOT/k8s"

require_command() {
  command -v "$1" >/dev/null 2>&1 || {
    printf 'error: required command not found: %s\n' "$1" >&2
    exit 127
  }
}

require_command kubectl
require_command python3
if ! command -v kubeconform >/dev/null 2>&1 && ! command -v docker >/dev/null 2>&1; then
  printf 'error: install kubeconform or Docker for offline Kubernetes schema validation\n' >&2
  exit 127
fi
mkdir -p "$OUTPUT_DIR"

for environment in local staging production; do
  rendered="$OUTPUT_DIR/$environment.yaml"
  kubectl kustomize "$K8S_ROOT/overlays/$environment" > "$rendered"
  printf 'Rendered %s to %s\n' "$environment" "$rendered"
  python3 - "$rendered" "$environment" <<'PY'
import sys
from pathlib import Path

text = Path(sys.argv[1]).read_text()
environment = sys.argv[2]
required = [
    "name: client", "name: server", "name: postgres", "name: rabbitmq", "name: redis",
    "name: auronix-client", "name: auronix-server",
]
missing = [item for item in required if item not in text]
if missing:
    raise SystemExit(f"{environment}: rendered configuration misses {', '.join(missing)}")
for forbidden in ("kind: Job", "kind: CronJob", "auronix-fraud", "fraud-model"):
    if forbidden in text:
        raise SystemExit(f"{environment}: unexpected model-training workload marker {forbidden!r}")
if environment in {"staging", "production"}:
    if "kind: Ingress" not in text or "kind: ExternalSecret" not in text:
        raise SystemExit(f"{environment}: ingress and external secret resources are required")
    if "kind: Secret\nmetadata:\n  name: auronix-secrets" in text:
        raise SystemExit(f"{environment}: local placeholder credentials must not ship to AWS")
PY
done

if command -v kubeconform >/dev/null 2>&1; then
  kubeconform -strict -summary -ignore-missing-schemas \
    "$OUTPUT_DIR/local.yaml" "$OUTPUT_DIR/staging.yaml" "$OUTPUT_DIR/production.yaml"
elif command -v docker >/dev/null 2>&1; then
  docker run --rm -v "$REPO_ROOT:/work" ghcr.io/yannh/kubeconform:v0.7.0 \
    -strict -summary -ignore-missing-schemas \
    /work/server/target/k8s/local.yaml \
    /work/server/target/k8s/staging.yaml \
    /work/server/target/k8s/production.yaml
else
  printf 'error: install kubeconform or Docker for offline Kubernetes schema validation\n' >&2
  exit 127
fi

printf 'Kubernetes offline validation passed.\n'
