#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
SERVER_ROOT="$(cd -- "$SCRIPT_DIR/.." && pwd)"
REPO_ROOT="$(cd -- "$SERVER_ROOT/.." && pwd)"
CLUSTER_NAME="auronix-validation"
NODE_IMAGE="kindest/node:v1.36.1"
KEEP_CLUSTER=false
DESTROY_CLUSTER=false
CREATED_CLUSTER=false
POSTGRES_SCALED_DOWN=false
SERVER_FORWARD_PID=""
CLIENT_FORWARD_PID=""
LOG_PID=""
SERVER_PORT="${AURONIX_KIND_SERVER_PORT:-18081}"
CLIENT_PORT="${AURONIX_KIND_CLIENT_PORT:-18420}"
NAMESPACE=auronix
IMAGE_V1=auronix-server:kind-v1
IMAGE_V2=auronix-server:kind-v2
CLIENT_IMAGE=auronix-client:kind
CONTEXT=""

usage() {
  cat <<'USAGE'
Usage: validate-k8s-kind.sh [--cluster-name NAME] [--node-image IMAGE]
                            [--keep-cluster | --destroy-cluster]

Creates or reuses only the named local Kind cluster. All kubectl calls use its
explicit kind-NAME context. A cluster created by this script is deleted on exit
unless --keep-cluster is supplied. Existing clusters are preserved unless
--destroy-cluster is explicitly supplied.
USAGE
}

while (($#)); do
  case "$1" in
    --cluster-name) CLUSTER_NAME="${2:?missing cluster name}"; shift 2 ;;
    --node-image) NODE_IMAGE="${2:?missing node image}"; shift 2 ;;
    --keep-cluster) KEEP_CLUSTER=true; shift ;;
    --destroy-cluster) DESTROY_CLUSTER=true; shift ;;
    -h|--help) usage; exit 0 ;;
    *) printf 'error: unknown option: %s\n' "$1" >&2; usage >&2; exit 2 ;;
  esac
done
if [[ "$KEEP_CLUSTER" == true && "$DESTROY_CLUSTER" == true ]]; then
  printf 'error: --keep-cluster and --destroy-cluster cannot be used together\n' >&2
  exit 2
fi
CONTEXT="kind-$CLUSTER_NAME"

require_command() {
  command -v "$1" >/dev/null 2>&1 || {
    printf 'error: required command not found: %s\n' "$1" >&2
    exit 127
  }
}

k() { kubectl --context "$CONTEXT" "$@"; }

collect_diagnostics() {
  if [[ -z "$CONTEXT" ]] || ! kubectl config get-contexts -o name 2>/dev/null | grep -Fxq "$CONTEXT"; then
    return
  fi
  printf '\nKind validation diagnostics (%s):\n' "$CONTEXT" >&2
  k -n "$NAMESPACE" get pods -o wide >&2 || true
  k -n "$NAMESPACE" get deployments,statefulsets,services,pvc >&2 || true
  k -n "$NAMESPACE" get events --sort-by=.lastTimestamp >&2 || true
  k -n "$NAMESPACE" logs deployment/server --tail=160 >&2 || true
}

stop_forward() {
  local pid="$1"
  [[ -n "$pid" ]] || return 0
  kill "$pid" 2>/dev/null || true
  wait "$pid" 2>/dev/null || true
}

restore_postgres() {
  if [[ "$POSTGRES_SCALED_DOWN" == true ]] && [[ -n "$CONTEXT" ]] && kubectl config get-contexts -o name 2>/dev/null | grep -Fxq "$CONTEXT"; then
    k -n "$NAMESPACE" scale statefulset/postgres --replicas=1 >/dev/null 2>&1 || true
    k -n "$NAMESPACE" rollout status statefulset/postgres --timeout=240s >/dev/null 2>&1 || true
    POSTGRES_SCALED_DOWN=false
  fi
}

cleanup() {
  local status=$?
  trap - EXIT INT TERM
  stop_forward "$SERVER_FORWARD_PID"
  stop_forward "$CLIENT_FORWARD_PID"
  stop_forward "$LOG_PID"
  restore_postgres
  if ((status != 0)); then collect_diagnostics; fi
  if [[ "$DESTROY_CLUSTER" == true || ( "$CREATED_CLUSTER" == true && "$KEEP_CLUSTER" != true ) ]]; then
    kind delete cluster --name "$CLUSTER_NAME" >/dev/null 2>&1 || true
  fi
  exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

for tool in docker kind kubectl curl python3; do require_command "$tool"; done
kind version
kubectl version --client=true
docker version >/dev/null

clusters="$(kind get clusters)"
if grep -Fxq "$CLUSTER_NAME" <<<"$clusters"; then
  printf 'Reusing local Kind cluster %s\n' "$CLUSTER_NAME"
else
  kind create cluster --name "$CLUSTER_NAME" --image "$NODE_IMAGE" --wait 5m
  CREATED_CLUSTER=true
fi

if ! kubectl config get-contexts -o name | grep -Fxq "$CONTEXT"; then
  printf 'error: Kind did not create the expected kube context %s\n' "$CONTEXT" >&2
  exit 1
fi
python3 - "$CONTEXT" <<'PY'
import json
import subprocess
import sys

context = sys.argv[1]
result = subprocess.run(
    ["kubectl", "config", "view", "--minify", "--context", context, "-o", "json"],
    check=True,
    capture_output=True,
    text=True,
)
server = json.loads(result.stdout)["clusters"][0]["cluster"]["server"]
from urllib.parse import urlparse
host = urlparse(server).hostname
if host not in {"localhost", "127.0.0.1", "::1"}:
    raise SystemExit(f"Refusing non-local Kubernetes endpoint for {context}: {server}")
print(f"Verified local Kind API endpoint: {server}")
PY
k cluster-info

bash "$SCRIPT_DIR/validate-k8s-offline.sh"
docker build -t "$IMAGE_V1" -t "$IMAGE_V2" "$SERVER_ROOT"
docker build --build-arg API_URL=/api -t "$CLIENT_IMAGE" "$REPO_ROOT/client"
kind load docker-image "$IMAGE_V1" "$IMAGE_V2" "$CLIENT_IMAGE" --name "$CLUSTER_NAME"

k apply -k "$SERVER_ROOT/k8s/overlays/local"
for resource in statefulset/postgres statefulset/rabbitmq deployment/redis deployment/server deployment/client; do
  k -n "$NAMESPACE" rollout status "$resource" --timeout=420s
done

assert_no_bad_pods() {
  k -n "$NAMESPACE" get pods -o json | python3 -c '
import json,sys
for pod in json.load(sys.stdin)["items"]:
    phase=pod["status"].get("phase")
    name=pod["metadata"]["name"]
    if phase in {"Pending","Failed","Unknown"}:
        raise SystemExit(f"pod {name} is {phase}")
    for container in pod["status"].get("containerStatuses", []):
        waiting=container.get("state", {}).get("waiting", {})
        if waiting.get("reason") in {"CrashLoopBackOff","ImagePullBackOff","ErrImagePull","Error"}:
            container_name=container["name"]
            reason=waiting["reason"]
            raise SystemExit(f"pod {name} container {container_name} is {reason}")
'
}

assert_pvc_bound() {
  k -n "$NAMESPACE" get pvc -o json | python3 -c '
import json,sys
items=json.load(sys.stdin)["items"]
if not items:
    raise SystemExit("no application PVCs were created")
for pvc in items:
    phase=pvc["status"].get("phase")
    name=pvc["metadata"]["name"]
    if phase != "Bound":
        raise SystemExit(f"PVC {name} is {phase}")
print(f"{len(items)} application PVCs are Bound")
'
}

assert_probes() {
  k -n "$NAMESPACE" get deployment server -o json | python3 -c '
import json,sys
container=next(c for c in json.load(sys.stdin)["spec"]["template"]["spec"]["containers"] if c["name"]=="server")
for probe in ("startupProbe","livenessProbe","readinessProbe"):
    if probe not in container:
        raise SystemExit(f"server {probe} is missing")
print("server startup, liveness, and readiness probes are configured")
'
}

check_dependencies() {
  k -n "$NAMESPACE" exec statefulset/postgres -- sh -ec 'pg_isready -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
  k -n "$NAMESPACE" exec statefulset/rabbitmq -- rabbitmq-diagnostics -q ping
  k -n "$NAMESPACE" exec statefulset/rabbitmq -- rabbitmq-diagnostics -q check_port_connectivity
  k -n "$NAMESPACE" exec deployment/redis -- redis-cli ping
  printf 'PostgreSQL, RabbitMQ, and Redis are reachable from their workloads.\n'
}

start_forwards() {
  kubectl --context "$CONTEXT" -n "$NAMESPACE" port-forward --address 127.0.0.1 "service/auronix-server" "$SERVER_PORT:8080" >"$SERVER_ROOT/target/k8s/kind-server-port-forward.log" 2>&1 &
  SERVER_FORWARD_PID=$!
  kubectl --context "$CONTEXT" -n "$NAMESPACE" port-forward --address 127.0.0.1 "service/auronix-client" "$CLIENT_PORT:80" >"$SERVER_ROOT/target/k8s/kind-client-port-forward.log" 2>&1 &
  CLIENT_FORWARD_PID=$!
}

wait_http() {
  local url="$1" deadline=$((SECONDS + 180))
  until curl --fail --silent --show-error --max-time 5 "$url" >/dev/null 2>&1; do
    if ((SECONDS >= deadline)); then
      printf 'error: %s did not become healthy\n' "$url" >&2
      return 1
    fi
    sleep 3
  done
  printf '%s ok\n' "$url"
}

check_health_and_client_route() {
  wait_http "http://127.0.0.1:$SERVER_PORT/actuator/health"
  wait_http "http://127.0.0.1:$SERVER_PORT/actuator/health/liveness"
  wait_http "http://127.0.0.1:$SERVER_PORT/actuator/health/readiness"
  wait_http "http://127.0.0.1:$CLIENT_PORT/healthz"
  wait_http "http://127.0.0.1:$CLIENT_PORT/api/actuator/health/readiness"
}

check_pod_replacement() {
  local old_pod new_pod
  old_pod="$(k -n "$NAMESPACE" get pods -l app.kubernetes.io/component=server -o jsonpath='{.items[0].metadata.name}')"
  k -n "$NAMESPACE" logs "$old_pod" --tail=80
  k -n "$NAMESPACE" delete pod "$old_pod"
  k -n "$NAMESPACE" rollout status deployment/server --timeout=240s
  new_pod="$(k -n "$NAMESPACE" get pods -l app.kubernetes.io/component=server -o jsonpath='{.items[0].metadata.name}')"
  [[ "$old_pod" != "$new_pod" ]] || { printf 'error: server pod was not replaced\n' >&2; return 1; }
  start_forwards
  check_health_and_client_route
}

check_graceful_shutdown() {
  local pod log_file start elapsed
  pod="$(k -n "$NAMESPACE" get pods -l app.kubernetes.io/component=server -o jsonpath='{.items[0].metadata.name}')"
  log_file="$SERVER_ROOT/target/k8s/kind-graceful-shutdown.log"
  k -n "$NAMESPACE" logs -f "$pod" >"$log_file" 2>&1 &
  LOG_PID=$!
  sleep 3
  start=$SECONDS
  k -n "$NAMESPACE" delete pod "$pod" --wait=false
  sleep 15
  k -n "$NAMESPACE" wait "pod/$pod" --for=delete --timeout=60s
  elapsed=$((SECONDS - start))
  k -n "$NAMESPACE" rollout status deployment/server --timeout=240s
  start_forwards
  stop_forward "$LOG_PID"
  LOG_PID=""
  grep -q 'Commencing graceful shutdown' "$log_file" || { printf 'error: graceful shutdown was not observed in Spring logs\n' >&2; return 1; }
  ((elapsed <= 45)) || { printf 'error: server pod shutdown took %ss, over its 45s grace period\n' "$elapsed" >&2; return 1; }
  printf 'Graceful shutdown observed in %ss.\n' "$elapsed"
}

check_rollout_rollback() {
  k -n "$NAMESPACE" set image deployment/server "server=$IMAGE_V2"
  k -n "$NAMESPACE" rollout status deployment/server --timeout=240s
  start_forwards
  wait_http "http://127.0.0.1:$CLIENT_PORT/api/actuator/health/readiness"
  [[ "$(k -n "$NAMESPACE" get deployment server -o jsonpath='{.spec.template.spec.containers[0].image}')" == "$IMAGE_V2" ]]
  k -n "$NAMESPACE" rollout history deployment/server
  k -n "$NAMESPACE" rollout undo deployment/server
  k -n "$NAMESPACE" rollout status deployment/server --timeout=240s
  start_forwards
  wait_http "http://127.0.0.1:$CLIENT_PORT/api/actuator/health/readiness"
  [[ "$(k -n "$NAMESPACE" get deployment server -o jsonpath='{.spec.template.spec.containers[0].image}')" == "$IMAGE_V1" ]]
  printf 'Server rollout and rollback passed.\n'
}

check_readiness_failure() {
  local initial_restarts ready=false current_restarts deadline ready_replicas failure=""
  initial_restarts="$(k -n "$NAMESPACE" get pods -l app.kubernetes.io/component=server -o jsonpath='{.items[0].status.containerStatuses[0].restartCount}')"
  k -n "$NAMESPACE" scale statefulset/postgres --replicas=0
  POSTGRES_SCALED_DOWN=true
  deadline=$((SECONDS + 120))
  while ((SECONDS < deadline)); do
    if ! current_restarts="$(k -n "$NAMESPACE" get pods -l app.kubernetes.io/component=server -o jsonpath='{.items[0].status.containerStatuses[0].restartCount}')"; then
      failure="could not read server restart count during PostgreSQL outage"
      break
    fi
    if [[ "$current_restarts" != "$initial_restarts" ]]; then
      failure="server liveness restarted during a DB outage"
      break
    fi
    ready_replicas="$(k -n "$NAMESPACE" get deployment server -o jsonpath='{.status.readyReplicas}')"
    if [[ -z "$ready_replicas" || "$ready_replicas" == 0 ]]; then
      ready=true
      break
    fi
    sleep 5
  done
  k -n "$NAMESPACE" scale statefulset/postgres --replicas=1
  POSTGRES_SCALED_DOWN=false
  k -n "$NAMESPACE" rollout status statefulset/postgres --timeout=240s
  k -n "$NAMESPACE" rollout status deployment/server --timeout=240s
  start_forwards
  check_health_and_client_route
  [[ -z "$failure" ]] || { printf 'error: %s\n' "$failure" >&2; return 1; }
  [[ "$ready" == true ]] || { printf 'error: readiness did not fail when PostgreSQL was unavailable\n' >&2; return 1; }
  printf 'Readiness failure behavior passed.\n'
}

check_persistent_data() {
  k -n "$NAMESPACE" exec statefulset/postgres -- sh -ec 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "CREATE TABLE IF NOT EXISTS kind_validation_marker (value integer PRIMARY KEY); INSERT INTO kind_validation_marker VALUES (1) ON CONFLICT DO NOTHING"'
  assert_pvc_bound
  local before after
  before="$(k -n "$NAMESPACE" get pvc postgres-data-postgres-0 -o jsonpath='{.spec.volumeName}')"
  k -n "$NAMESPACE" delete pod postgres-0
  k -n "$NAMESPACE" rollout status statefulset/postgres --timeout=240s
  after="$(k -n "$NAMESPACE" get pvc postgres-data-postgres-0 -o jsonpath='{.spec.volumeName}')"
  [[ "$before" == "$after" ]]
  k -n "$NAMESPACE" exec statefulset/postgres -- sh -ec 'test "$(psql -At -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT value FROM kind_validation_marker")" = 1'
  printf 'PostgreSQL test data survived pod replacement on PVC %s.\n' "$after"
}

assert_no_model_workload() {
  if k -n "$NAMESPACE" get deployments,statefulsets,jobs,cronjobs -o name | grep -Ei 'fraud|model'; then
    printf 'error: unexpected fraud-model workload was found in Kubernetes\n' >&2
    return 1
  fi
  printf 'No fraud-model training workload exists in Kind.\n'
}

mkdir -p "$SERVER_ROOT/target/k8s"
assert_probes
k -n "$NAMESPACE" get pods -o wide
check_dependencies
assert_pvc_bound
start_forwards
check_health_and_client_route
check_persistent_data
check_pod_replacement
check_graceful_shutdown
check_rollout_rollback
check_readiness_failure
k -n "$NAMESPACE" scale deployment/server --replicas=3
k -n "$NAMESPACE" rollout status deployment/server --timeout=240s
[[ "$(k -n "$NAMESPACE" get deployment server -o jsonpath='{.status.readyReplicas}')" == "3" ]]
check_health_and_client_route
assert_no_model_workload
assert_no_bad_pods
printf 'Kind integration validation passed.\n'
