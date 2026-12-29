# Operations and validation

## Local Compose

From the repository root, start the complete local application stack with `make up`. Client traffic goes to `/api`; Nginx proxies to the server using the Compose service URL at runtime. Stop containers and keep named volumes with `make down`. The separate `make clean-local-volumes` command deletes the local database and broker volumes.

Run the local startup and smoke checks with:

```sh
bash server/scripts/validate-local.sh
```

This starts local Compose services, waits for PostgreSQL, RabbitMQ, Redis, server, and client health, checks the client API proxy and server probes, then runs Maven tests and package. The script does not remove local volumes.

## Local tests and images

```sh
cd server
./mvnw test
./mvnw package -DskipTests
cd ..
docker build -t auronix-server:local ./server
docker build --build-arg API_URL=/api -t auronix-client:local ./client
```

Run the PostgreSQL Testcontainers integration suite with `bash server/scripts/validate-testcontainers.sh`.

## Offline infrastructure validation

Run Terraform and Kubernetes validation before any cloud preflight:

```sh
make validate-terraform
make validate-k8s
make validate
```

The scripts use paths relative to themselves, so they work from any current directory. `validate-all.sh --skip-compose` runs Maven, Testcontainers, both local image builds, offline Kustomize/kubeconform checks, Terraform tests, and Trivy. Add `--include-kind` to run the disposable local Kind integration check.

## Kind integration

```sh
make validate-kind
```

The script only uses the named `kind-auronix-validation` context after verifying its API URL is loopback. It does not switch kubeconfig context or contact AWS. By default it deletes a cluster it created and preserves an existing one. `--keep-cluster` retains a newly created local cluster; `--destroy-cluster` explicitly deletes the named local cluster when finished.

## AWS preflight

After local checks, configure separate ignored backend and tfvars files for AWS and Kubernetes. Run `AURONIX_EXPECTED_AWS_ACCOUNT=123456789012 AURONIX_AWS_REGION=us-east-1 AURONIX_ENVIRONMENT=staging make aws-preflight` from a VPC-connected runner or an approved VPN/SSM path. The expected 12-digit account is required; the script verifies AWS identity/account and selected region, plans both Terraform roots into saved files, reports creates/updates/replacements/deletes and stops on destructive changes, checks EKS access, then server-side dry-runs and diffs the rendered full production/staging overlay. It never applies or destroys resources. The Kubernetes API and PostgreSQL remain private.

## Persistence and service notes

PostgreSQL and RabbitMQ are single-replica StatefulSets with retained EBS PVCs in AWS. Pod replacement can recover the volume; it does not provide failover or backup. Redis is ephemeral cache state. Use an authorized in-VPC PostgreSQL backup runner, encrypted/versioned S3 storage, and tested restore procedures. The external fraud-model CLI needs a private route to PostgreSQL; it is not a Kubernetes workload.

The Spring readiness endpoint includes DB, RabbitMQ, Redis, and process state. Liveness is process-focused. RabbitMQ redeliveries are expected and consumers deduplicate by event ID. Redis Pub/Sub is not durable; clients can recover persisted state over HTTP after reconnecting.
