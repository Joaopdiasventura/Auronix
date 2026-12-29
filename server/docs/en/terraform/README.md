# Terraform infrastructure

Terraform has two independent state roots. Kustomize is the single source for application workload definitions.

```text
infra/terraform/aws/          VPC, EKS, ECR, workload IAM, EBS CSI
infra/terraform/kubernetes/   add-ons and Kustomize-rendered workloads
k8s/base/                     shared client, server, PostgreSQL, RabbitMQ, Redis
k8s/overlays/{local,staging,production}/
```

The `models/` project is intentionally outside Kubernetes. It remains a separately run Python CLI that trains a candidate and publishes to the private PostgreSQL registry.

## AWS stack

`infra/terraform/aws` uses Terraform `>= 1.6.0`, AWS provider `~> 5.0`, VPC module `~> 5.0`, EKS module `~> 20.0`, and IAM module `~> 5.0`. It provisions public and private subnets, NAT, EKS managed nodes, immutable-tag ECR repositories for client/server, cluster OIDC, the EBS CSI add-on and its IRSA role, the AWS Load Balancer Controller policy/role, and a Secrets Manager-scoped External Secrets IRSA role.

The EKS API is private by default. Run management commands from the VPC or an approved VPN/SSM path. Private nodes use NAT for outbound registry and AWS API access. `production.tfvars.example` uses a NAT gateway per AZ; staging uses a single NAT gateway to reduce cost. Neither layout makes the in-cluster database or broker highly available.

The node security group keeps the cluster, kubelet, DNS, webhook, and node-to-node ingress rules required by EKS. Egress is restricted to the VPC CIDR, TCP 443, and UDP 123 to the AWS Time Sync link-local address; node image pulls and AWS API access reach required public endpoints through NAT. The Trivy ignore file suppresses only AVD-AWS-0104 because that check does not account for the TCP 443 port restriction. The AWS stack can be initialized, planned, formatted, validated, and tested without initializing or planning the Kubernetes stack. Its LBC role uses the IAM policy shipped for the pinned controller release from the [upstream v3.6.3 policy](https://github.com/kubernetes-sigs/aws-load-balancer-controller/blob/v3.6.3/docs/install/iam_policy.json). S3 backend bucket creation is an account bootstrap prerequisite and is not managed by these roots. Use a versioned, encrypted S3 state bucket with lockfile support. Staging and production each have separate backend examples, and AWS/Kubernetes use separate state keys. Actual `.hcl` backend files and `.tfvars` files are ignored.

## Kubernetes stack

`infra/terraform/kubernetes` uses pinned AWS, External, Helm, and `alekc/kubectl` provider versions. It reads the existing EKS cluster, installs pinned External Secrets `3.0.0` and AWS Load Balancer Controller `3.6.3` charts, renders the chosen Kustomize overlay, and manages each manifest through the Kubernetes provider. The `render_manifests.py` helper only calls `kubectl kustomize` and substitutes the non-secret environment inputs supplied to Terraform.

Staging/production Kustomize includes the application namespace, client and server Deployments and internal Services, PostgreSQL and RabbitMQ StatefulSets and Services, ephemeral Redis Deployment and Service, HPA, metrics-server, encrypted gp3 StorageClass, ALB Ingress, and External Secrets resources. PostgreSQL, RabbitMQ, and Redis have no external Service or Ingress. The production client image is configured with `/api` and Nginx proxies it to the in-cluster server; client images can be promoted without environment-specific Angular builds.

`ExternalSecret` reads one named AWS Secrets Manager JSON secret. Its JSON properties must include `POSTGRES_ADMIN_USERNAME`, `POSTGRES_ADMIN_PASSWORD`, `APP_DB_USERNAME`, `APP_DB_PASSWORD`, `RABBITMQ_USERNAME`, `RABBITMQ_PASSWORD`, and `JWT_SECRET`. The AWS role is limited to the configured secret ARN and trusted for `auronix:external-secrets-reader`. Terraform stores the secret ARN and IAM policy, never secret values. The Postgres init script does not create a model publisher role in staging/production. Give the manual Python publisher runner a separate least-privilege secret/role containing only model publisher credentials; provision that role in PostgreSQL through a controlled one-time admin operation and apply the existing registry permission SQL.

## Environment and state setup

For each environment, copy the examples to the ignored filenames used by the preflight:

```sh
cp server/infra/terraform/aws/backend.staging.hcl.example server/infra/terraform/aws/backend.staging.hcl
cp server/infra/terraform/aws/environments/staging.tfvars.example server/infra/terraform/aws/environments/staging.tfvars
cp server/infra/terraform/kubernetes/backend.staging.hcl.example server/infra/terraform/kubernetes/backend.staging.hcl
cp server/infra/terraform/kubernetes/environments/staging.tfvars.example server/infra/terraform/kubernetes/environments/staging.tfvars
```

Use `production` for production files. Configure the backend bucket and key, an existing Secrets Manager secret ARN, ECR image tags or digests, an ACM certificate ARN, and the DNS host. Secret values belong in AWS Secrets Manager. Review the IAM policy scope and cluster identity before any apply.

## Required order for manual provisioning

1. Securely create the environment JSON secret in AWS Secrets Manager and provision the encrypted/versioned state bucket.
2. Initialize and plan the AWS root. Inspect the saved plan before a deliberate manual apply.
3. Configure kube access through the private network. The alias below is used by the sample K8s tfvars.
4. Initialize and plan the Kubernetes root. Inspect the saved plan before a deliberate manual apply.

Example commands (these are deliberate administrator commands, not validation script or CI commands):

```sh
terraform -chdir=server/infra/terraform/aws init -backend-config=backend.staging.hcl
terraform -chdir=server/infra/terraform/aws plan -var-file=environments/staging.tfvars -out=staging.tfplan
# After reviewing the plan and authorizing it: terraform -chdir=server/infra/terraform/aws apply staging.tfplan
aws eks update-kubeconfig --region us-east-1 --name auronix-staging --alias auronix-staging
terraform -chdir=server/infra/terraform/kubernetes init -backend-config=backend.staging.hcl
terraform -chdir=server/infra/terraform/kubernetes plan -var-file=environments/staging.tfvars -out=staging-kubernetes.tfplan
# After reviewing the plan and authorizing it: terraform -chdir=server/infra/terraform/kubernetes apply staging-kubernetes.tfplan
```

GitHub Actions and validation scripts do not run applies or destroys. `make aws-preflight` is read-only: it checks account and EKS access, saves both stack plans, reports creates/updates/replacements/deletes and fails on any destructive plan, then runs server-side dry-run and diff for the rendered configuration. It requires the correct private EKS network path and configured local backend/tfvars files. On a brand-new cluster, server-side validation of External Secrets resources also requires the External Secrets CRDs already to be present; the first deliberate Kubernetes apply installs the Helm chart and its CRDs before applying those resources.

## Persistence and recovery

PostgreSQL and RabbitMQ use one replica each with PVCs on encrypted gp3 and `Retain` reclaim behavior. This preserves volume data through pod replacement but is not HA and does not provide automatic database backups or broker replication. Redis intentionally uses an `emptyDir`, AOF and snapshots are disabled, and it is treated as a disposable cache.

A practical PostgreSQL backup is an authorized VPC runner using `kubectl exec` to stream a custom-format `pg_dump` into a protected file, followed by upload to a versioned S3 bucket with SSE-KMS and a restrictive backup role. Keep restore credentials separate. Regularly restore the dump into a fresh PVC/database and verify the application before moving traffic. This repository does not deploy a backup scheduler; backup cadence, retention, and restore drills must be configured operationally.

## Validation

Run local checks in this order:

```sh
make validate-terraform
make validate-k8s
make validate
make validate-kind       # optional local Kind integration; creates/reuses only kind-auronix-validation
```

`validate-terraform.sh` runs `terraform fmt -check`, `init -backend=false`, `validate`, `test`, then Trivy for both roots. `validate-k8s-offline.sh` renders all three environments with `kubectl kustomize`, checks that all five application components are present and no training workload is emitted, and runs strict kubeconform using the local binary or Docker fallback. The Kind script builds and loads local server/client images and tests pod readiness, client-to-server proxying, dependency connectivity, PVC persistence, rollout/rollback, and the absence of model workloads. It never selects the current kubeconfig context; all cluster calls target a verified loopback Kind API.

Only after local checks, configure ignored backend/tfvars files and run:

```sh
AURONIX_EXPECTED_AWS_ACCOUNT=123456789012 AURONIX_AWS_REGION=us-east-1 AURONIX_ENVIRONMENT=staging make aws-preflight
```

The preflight is connected but read-only. It does not change AWS infrastructure or Kubernetes resources.
