# GitHub Actions, CI, and security

The repository has one active workflow at `.github/workflows/ci.yml`, triggered by pushes, pull requests, and manual `workflow_dispatch`. It uses read-only repository permissions and cancels an older run for the same branch or pull request. It does not authenticate to AWS or Kubernetes, push images, upload build/workflow artifacts, apply Terraform, or deploy workloads.

## Validation coverage

The centralized workflow runs:

- Python 3.13 locked dependency sync and fraud-model tests, then a local training-job container build.
- Java 25 Maven tests and a required PostgreSQL Testcontainers integration test that fails if the report is missing, skipped, or unsuccessful.
- Angular lint, tests, three API-target checks, and a production build with Node 24.11.1 and Yarn 1.22.22.
- Local server and client Docker builds (not pushed), offline Kubernetes overlay rendering/schema validation, and Terraform format/init/validate/test plus Trivy configuration scanning for both roots.

The scripts live under `server/scripts`; run them from any directory using root-relative Make targets:

```sh
make validate-angular
make validate-k8s
make validate-terraform
make validate
make validate-kind # opt-in local integration cluster
```

The client check asserts development `http://localhost:8080`, production `https://api-auronix.joaopdias.dev.br`, and Kubernetes `/api` builds remain distinct. The Kind check is a separate local opt-in and verifies its context API resolves to loopback before using it. No model-training workload is created in Kubernetes.

## CI and manual infrastructure flow

```mermaid
flowchart TD
    Change[Push, pull request, or manual workflow_dispatch] --> CI[GitHub Actions: tests, local image builds, Kustomize and Terraform validation]
    CI --> Result[Validation result only]
    CI -. no cloud credentials, publishing, artifacts, or deployment .-> Blocked[No infrastructure mutation path]

    Operator[Operator on approved workstation or private runner] --> Local[Run local validation sequence]
    Local --> Preflight[Read-only AWS preflight: identity, saved plans, EKS access, server-side dry-run and diff]
    Preflight --> Review[Review creates, updates, replacements, and deletes]
    Review -->|manual command after review| AWSApply[Operator applies reviewed AWS plan]
    AWSApply --> KubeAccess[Configure private EKS access]
    KubeAccess --> KubePlan[Plan Kubernetes Terraform stack]
    KubePlan --> KubeReview[Review Kubernetes plan]
    KubeReview -->|manual command after review| KubeApply[Operator applies reviewed Kubernetes plan]
```

AWS preflight is a connected but read-only operation and must follow local validation. It can create local saved plan files, check the configured AWS account and EKS access, and run Kubernetes server-side dry-run/diff; it never applies or destroys resources. Applying infrastructure is a deliberate manual operator command after reviewing the plan, documented in the [Terraform guide](../terraform/README.md). There is no automatic deployment workflow.

## Security boundaries

Production values stay in AWS Secrets Manager. Terraform receives secret ARNs and creates scoped workload identity; External Secrets syncs only the allowed runtime values to Kubernetes. Python publication remains outside Kubernetes and needs a private path to PostgreSQL, such as a VPC runner or approved VPN/SSM access. Do not put secret values in Git, Terraform variables, or Terraform-managed Kubernetes Secrets. See the [security guide](../security/README.md).
