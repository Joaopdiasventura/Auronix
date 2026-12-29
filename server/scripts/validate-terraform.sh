#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
SERVER_ROOT="$(cd -- "$SCRIPT_DIR/.." && pwd)"
REPO_ROOT="$(cd -- "$SERVER_ROOT/.." && pwd)"
TERRAFORM_ROOT="$REPO_ROOT/infra/terraform"

require_command() {
  command -v "$1" >/dev/null 2>&1 || {
    printf 'error: required command not found: %s\n' "$1" >&2
    exit 127
  }
}

require_command terraform
if ! command -v trivy >/dev/null 2>&1 && ! command -v docker >/dev/null 2>&1; then
  printf 'error: install trivy or Docker to run the Terraform configuration scan\n' >&2
  exit 127
fi

for stack in aws kubernetes; do
  stack_path="$TERRAFORM_ROOT/$stack"
  printf '\n==> Terraform stack: %s\n' "$stack"
  terraform -chdir="$stack_path" fmt -check -recursive
  terraform -chdir="$stack_path" init -backend=false -input=false
  terraform -chdir="$stack_path" validate
  terraform -chdir="$stack_path" test -no-color
 done

if command -v trivy >/dev/null 2>&1; then
  trivy config --severity HIGH,CRITICAL --exit-code 1 \
    --ignorefile "$TERRAFORM_ROOT/.trivyignore" \
    --skip-dirs "$TERRAFORM_ROOT/aws/.terraform" \
    --skip-dirs "$TERRAFORM_ROOT/kubernetes/.terraform" \
    "$TERRAFORM_ROOT"
elif command -v docker >/dev/null 2>&1; then
  docker run --rm -v "$REPO_ROOT:/work" aquasec/trivy:0.77.0 config \
    --severity HIGH,CRITICAL --exit-code 1 \
    --ignorefile /work/infra/terraform/.trivyignore \
    --skip-dirs /work/infra/terraform/aws/.terraform \
    --skip-dirs /work/infra/terraform/kubernetes/.terraform \
    /work/infra/terraform
else
  printf 'error: install trivy or Docker to run the Terraform configuration scan\n' >&2
  exit 127
fi

printf '\nTerraform validation passed. No AWS resources were created or changed.\n'
