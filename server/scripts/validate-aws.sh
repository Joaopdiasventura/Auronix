#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
SERVER_ROOT="$(cd -- "$SCRIPT_DIR/.." && pwd)"
REPO_ROOT="$(cd -- "$SERVER_ROOT/.." && pwd)"
TF_ROOT="$SERVER_ROOT/infra/terraform"
ENVIRONMENT="${AURONIX_ENVIRONMENT:-staging}"
AWS_REGION="${AURONIX_AWS_REGION:-us-east-1}"
CLUSTER_NAME="${AURONIX_CLUSTER_NAME:-auronix-$ENVIRONMENT}"
EXPECTED_ACCOUNT="${AURONIX_EXPECTED_AWS_ACCOUNT:-}"
AWS_TF="$TF_ROOT/aws"
K8S_TF="$TF_ROOT/kubernetes"
AWS_BACKEND="${AURONIX_AWS_BACKEND_CONFIG:-$AWS_TF/backend.$ENVIRONMENT.hcl}"
K8S_BACKEND="${AURONIX_K8S_BACKEND_CONFIG:-$K8S_TF/backend.$ENVIRONMENT.hcl}"
AWS_VARS="${AURONIX_AWS_TFVARS:-$AWS_TF/environments/$ENVIRONMENT.tfvars}"
K8S_VARS="${AURONIX_K8S_TFVARS:-$K8S_TF/environments/$ENVIRONMENT.tfvars}"
KUBE_CONTEXT="auronix-$ENVIRONMENT"
KUBECONFIG_PATH="$SERVER_ROOT/target/aws-preflight/$ENVIRONMENT/kubeconfig"
PLAN_DIR="$SERVER_ROOT/target/aws-preflight/$ENVIRONMENT"

usage() {
  cat <<'USAGE'
Read-only AWS/EKS preflight. This script never runs terraform apply/destroy or kubectl apply.

Required local files (copy the committed examples, then configure non-secret values):
  server/infra/terraform/aws/backend.ENV.hcl
  server/infra/terraform/kubernetes/backend.ENV.hcl
  server/infra/terraform/aws/environments/ENV.tfvars
  server/infra/terraform/kubernetes/environments/ENV.tfvars

Select ENV with AURONIX_ENVIRONMENT=staging|production. Set
AURONIX_EXPECTED_AWS_ACCOUNT to the exact 12-digit account you intend to inspect.
Optionally set AURONIX_AWS_REGION and AURONIX_CLUSTER_NAME.
USAGE
}

if [[ "${1:-}" == -h || "${1:-}" == --help ]]; then usage; exit 0; fi
if [[ "$ENVIRONMENT" != staging && "$ENVIRONMENT" != production ]]; then
  printf 'error: AURONIX_ENVIRONMENT must be staging or production\n' >&2
  exit 2
fi
if [[ ! "$EXPECTED_ACCOUNT" =~ ^[0-9]{12}$ ]]; then
  printf 'error: set AURONIX_EXPECTED_AWS_ACCOUNT to the expected 12-digit AWS account before preflight\n' >&2
  exit 2
fi
for tool in aws terraform kubectl python3; do
  command -v "$tool" >/dev/null 2>&1 || { printf 'error: required command not found: %s\n' "$tool" >&2; exit 127; }
done
for file in "$AWS_BACKEND" "$K8S_BACKEND" "$AWS_VARS" "$K8S_VARS"; do
  if [[ ! -f "$file" ]]; then
    printf 'error: required configuration file is missing: %s\n' "$file" >&2
    printf 'Copy the matching .example file and fill in environment-specific non-secret settings.\n' >&2
    exit 2
  fi
done

if ! identity="$(aws sts get-caller-identity --output json 2>&1)"; then
  printf 'error: AWS credentials are unavailable or expired:\n%s\n' "$identity" >&2
  exit 2
fi
account="$(python3 -c 'import json,sys; print(json.load(sys.stdin)["Account"])' <<<"$identity")"
arn="$(python3 -c 'import json,sys; print(json.load(sys.stdin)["Arn"])' <<<"$identity")"
printf 'AWS account: %s\nAWS identity: %s\nAWS region: %s\nEKS cluster: %s\n' "$account" "$arn" "$AWS_REGION" "$CLUSTER_NAME"
if [[ "$account" != "$EXPECTED_ACCOUNT" ]]; then
  printf 'error: AWS account mismatch: expected %s, received %s\n' "$EXPECTED_ACCOUNT" "$account" >&2
  exit 2
fi

mkdir -p "$PLAN_DIR"
aws_plan="$PLAN_DIR/aws.tfplan"
k8s_plan="$PLAN_DIR/kubernetes.tfplan"
terraform -chdir="$AWS_TF" init -input=false -backend-config="$AWS_BACKEND"
configured_cluster_raw="$(terraform -chdir="$AWS_TF" console -var-file="$AWS_VARS" -var="aws_region=$AWS_REGION" <<< 'format("%s-%s", var.cluster_name, var.environment)')"
configured_cluster="$(python3 -c 'import json,sys; print(json.load(sys.stdin))' <<<"$configured_cluster_raw")"
if [[ -n "${AURONIX_CLUSTER_NAME:-}" && "$CLUSTER_NAME" != "$configured_cluster" ]]; then
  printf 'error: AURONIX_CLUSTER_NAME %s does not match Terraform cluster name %s\n' "$CLUSTER_NAME" "$configured_cluster" >&2
  exit 2
fi
CLUSTER_NAME="$configured_cluster"
KUBE_CONTEXT="auronix-$ENVIRONMENT"
terraform -chdir="$AWS_TF" plan -input=false -var-file="$AWS_VARS" -var="aws_region=$AWS_REGION" -out="$aws_plan"

summarize_plan() {
  local label="$1" plan_file="$2" tf_dir="$3"
  terraform -chdir="$tf_dir" show -json "$plan_file" | python3 -c '
import json,sys
label=sys.argv[1]
plan=json.load(sys.stdin)
counts={"create":0,"update":0,"delete":0,"replace":0}
changes=[]
for item in plan.get("resource_changes", []):
    actions=item.get("change", {}).get("actions", [])
    if actions == ["create"]:
        counts["create"] += 1
    elif actions == ["update"]:
        counts["update"] += 1
    elif "delete" in actions and "create" in actions:
        counts["replace"] += 1
        counts["delete"] += 1
    elif actions == ["delete"]:
        counts["delete"] += 1
    if actions not in ([], ["no-op"], ["read"]):
        changes.append((item["address"], "+".join(actions)))
creates=counts["create"]
updates=counts["update"]
replacements=counts["replace"]
deletes=counts["delete"]
print(f"{label} plan: creates={creates}, updates={updates}, replacements={replacements}, destroys={deletes}")
for address, action in changes:
    print(f"  {action}: {address}")
if counts["delete"]:
    raise SystemExit(f"{label} plan includes destructive changes; refusing preflight")
' "$label"
}
summarize_plan "AWS" "$aws_plan" "$AWS_TF"

cluster_json="$(aws eks describe-cluster --region "$AWS_REGION" --name "$CLUSTER_NAME" --output json)"
python3 -c 'import json,sys; c=json.load(sys.stdin)["cluster"]; print("EKS status:", c["status"]); assert c["status"] == "ACTIVE", "EKS cluster is not ACTIVE"' <<<"$cluster_json"
mkdir -p "$(dirname -- "$KUBECONFIG_PATH")"
aws eks update-kubeconfig --region "$AWS_REGION" --name "$CLUSTER_NAME" --alias "$KUBE_CONTEXT" --kubeconfig "$KUBECONFIG_PATH"
export KUBECONFIG="$KUBECONFIG_PATH"
kubectl --context "$KUBE_CONTEXT" cluster-info
kubectl --context "$KUBE_CONTEXT" get nodes -o wide
kubectl --context "$KUBE_CONTEXT" get namespaces

terraform -chdir="$K8S_TF" init -input=false -backend-config="$K8S_BACKEND"
terraform -chdir="$K8S_TF" plan -input=false -var-file="$K8S_VARS" \
  -var="aws_region=$AWS_REGION" -var="cluster_name=$CLUSTER_NAME" \
  -var="kubeconfig_path=$KUBECONFIG_PATH" -var="kubeconfig_context=$KUBE_CONTEXT" -out="$k8s_plan"
summarize_plan "Kubernetes" "$k8s_plan" "$K8S_TF"

render_query_raw="$(terraform -chdir="$K8S_TF" console -var-file="$K8S_VARS" \
  -var="aws_region=$AWS_REGION" -var="cluster_name=$CLUSTER_NAME" \
  -var="kubeconfig_path=$KUBECONFIG_PATH" -var="kubeconfig_context=$KUBE_CONTEXT" <<'HCL'
jsonencode({
  environment = var.environment,
  aws_region = var.aws_region,
  server_image = var.server_image,
  client_image = var.client_image,
  ingress_host = var.ingress_host,
  certificate_arn = var.certificate_arn,
  external_secrets_role_arn = var.external_secrets_role_arn,
  secrets_manager_secret_name = var.secrets_manager_secret_name
})
HCL
)"
render_query="$(python3 -c 'import json,sys; value=json.load(sys.stdin); assert isinstance(value, str); print(value)' <<<"$render_query_raw")"
rendered_json="$(python3 "$K8S_TF/render/render_manifests.py" <<<"$render_query")"
rendered_file="$PLAN_DIR/rendered-kubernetes.yaml"
python3 -c '
import json
import sys
from pathlib import Path
resources = json.load(sys.stdin)
Path(sys.argv[1]).write_text("\n---\n".join(resources[key] for key in sorted(resources)) + "\n")
' "$rendered_file" <<<"$rendered_json"
kubectl --context "$KUBE_CONTEXT" apply --dry-run=server --validate=true -f "$rendered_file"
set +e
kubectl --context "$KUBE_CONTEXT" diff -f "$rendered_file"
diff_status=$?
set -e
if ((diff_status > 1)); then
  printf 'error: kubectl diff failed with status %s\n' "$diff_status" >&2
  exit "$diff_status"
fi
printf '\nRead-only AWS preflight passed. Saved plans: %s and %s\n' "$aws_plan" "$k8s_plan"
printf 'No AWS resources or Kubernetes resources were changed.\n'
