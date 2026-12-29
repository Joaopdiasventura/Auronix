# Auronix

Auronix is a Spring Boot application with PostgreSQL, RabbitMQ, Redis, and an Angular client. The root Docker Compose file is the local development entry point. It preserves the existing architecture: RabbitMQ carries durable transfer and notification work, Redis distributes realtime notification events, and PostgreSQL stores the ledger, transfer state, and fraud model registry.

Python is an offline training job. Java loads the active model and calculates live transfer scores before settlement. The model bootstrap is explicit and does not run during normal application startup.

## First-time local setup

Install Docker Engine or Docker Desktop with the Compose v2 plugin (2.20 or newer), Git, and Bash. `make` is optional; each Makefile target has an equivalent script or Compose command. The stack builds its own Java, Node, and Python containers, so those runtimes are not required just to run the application.

For `make validate`, also install JDK 25, Node.js 24.11.1, Yarn 1.22.22, Terraform 1.17.3, kubectl 1.36.8, Python 3.13, and `curl`, plus Trivy 0.77.0 or Docker for its scanner fallback. `make validate-kind` also requires Kind 0.33.0. The AWS preflight additionally requires AWS CLI, configured AWS access from the private network, local backend/tfvars files, and the explicit expected account ID.

Copy the sample configuration and use local-only credentials:

```sh
cp .env.example .env
```

The example values are placeholders for a developer machine. `.env` is ignored by Git. Compose reports a clear error if required settings are missing.

Start the complete application:

```sh
make up
```

This builds and starts PostgreSQL, RabbitMQ, Redis, the Spring Boot server, and the Angular client served by Nginx. On first startup, Flyway applies the one production migration, `V1__initial_schema.sql`, and Hibernate validates the schema. This V1-only migration set is intended for fresh databases. Databases with a different or pre-existing Flyway history are not automatically supported and require a deliberate compatibility strategy. Never rewrite or delete applied migration history in a persistent or deployed database. RabbitMQ and Redis keep their existing exchange, queue, and notification pub/sub behavior. The fraud-model container has a tools profile and is excluded from ordinary startup.

The local PostgreSQL volume is named `auronix-local-postgres`. If it contains only disposable local development data, the explicit reset procedure below removes that database volume so the next startup can initialize it from V1. Do not run it for data you need to keep:

```sh
docker compose down
docker volume rm auronix-local-postgres
docker compose up -d --build --wait
```

This reset command was not run as part of this change. Persistent and deployed databases must stay on their existing migration history until a separately planned compatibility strategy is in place.

Open the client at [http://localhost:4200](http://localhost:4200). The server is at [http://localhost:8080](http://localhost:8080), with readiness at [http://localhost:8080/actuator/health/readiness](http://localhost:8080/actuator/health/readiness). The RabbitMQ management UI is at [http://localhost:15672](http://localhost:15672); use the local values from `.env`.

To run Angular directly with `npm start` instead of the Compose client container, start only the local backend and its dependencies from the repository root, then start Angular in a second terminal:

```sh
docker compose up -d --build --wait db queue cache server
cd client
yarn install --frozen-lockfile
npm start
```

The development build calls `http://localhost:8080` directly, so this workflow needs no client container, Nginx, or Kubernetes. The production Angular build uses `https://api-auronix.joaopdias.dev.br`. The Kubernetes image explicitly uses the `kubernetes` Angular configuration, which compiles `/api`; Nginx proxies that same-origin path to the internal server Service. Compose uses the same `/api` image configuration and sets `API_UPSTREAM=server:<configured port>` on its client container.

## Fraud model bootstrap

Run the repeatable full pipeline:

```sh
make fraud-model
```

The script waits for the server and database migration, applies the registry grants for the locally provisioned publisher role, generates synthetic JSONL and account inventory, validates every row, trains and evaluates the versioned candidate, publishes it, promotes it if needed, and verifies the active version. Outputs are stored under `.local/fraud/`, which is ignored by Git.

The seed, account/event counts, simulated duration, fraud rate, training seed, review ceiling, and promotion attribution are configured in `.env`. The default uses 20,000 attempts over 30 days at a 2% final fraud rate. Identical data and training settings produce the same artifact version and checksum. If an existing registry version has different content, publication fails instead of replacing it.

For an offline check of the generator, validation, training, and evaluation stages without starting PostgreSQL or the application services, run:

```sh
scripts/bootstrap-fraud-model.sh --offline-check
```

The offline check uses `.env.example` when `.env` does not exist. To run individual commands through the same container and mounted output directory:

```sh
docker compose --profile tools run --rm --user "$(id -u):$(id -g)" fraud-model generate --seed 574749 --accounts 100 --events 20000 --duration-days 30 --fraud-rate 0.02 --output /work/data/auronix_synthetic.jsonl
docker compose --profile tools run --rm --user "$(id -u):$(id -g)" fraud-model validate /work/data/auronix_synthetic.jsonl
docker compose --profile tools run --rm --user "$(id -u):$(id -g)" fraud-model train /work/data/auronix_synthetic.jsonl --output /work/data/fraud_model_candidate.json --max-review-rate 0.20
docker compose --profile tools run --rm --user "$(id -u):$(id -g)" fraud-model evaluate /work/data/auronix_synthetic.jsonl /work/data/fraud_model_candidate.json
```

The full bootstrap calls the existing `auronix-fraud` CLI for publication and explicit promotion. Review thresholds route transfers for review and do not automatically block them. Synthetic results demonstrate the pipeline only; they do not establish performance against real-world fraud.

## Configuration and service health

Local settings live in the root `.env`. The Compose network uses `db`, `queue`, and `cache` as container hostnames. Java receives the internal JDBC, AMQP, and Redis endpoints; the model job receives PostgreSQL host, database, and publisher credentials. The client image always uses the relative `/api` path and Nginx proxies to the configured internal server service, so the image can move between environments without rebuilding.

Check service health and logs:

```sh
docker compose ps
docker compose logs -f --tail=200
docker compose exec db sh -c 'pg_isready -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
docker compose exec queue rabbitmq-diagnostics -q ping
docker compose exec cache redis-cli ping
```

The database and broker state use named volumes. PostgreSQL is published on the configured database host port, RabbitMQ exposes AMQP and its management UI, and Redis stays on the internal Compose network. The bootstrap grants the configured publisher role candidate insert/select and promotion-function access; the server runs as the configured application role.

## Developer commands

| Command                    | Action                                                                    |
| -------------------------- | ------------------------------------------------------------------------- |
| `make up`                  | Build and start the full local stack, waiting for healthy services        |
| `make down`                | Stop containers and preserve named volumes                                |
| `make logs`                | Follow logs for the local stack                                           |
| `make fraud-model`         | Run generation through active model verification                          |
| `make check-local`         | Validate Compose and scripts, run offline bootstrap, and run Python tests |
| `make clean-local-volumes` | **Destructively remove** database and broker volumes                      |
| `make validate-k8s`        | Render and validate all local, staging, and production Kubernetes overlays |
| `make validate-terraform`  | Validate both Terraform stacks and scan their configuration                |
| `make validate-angular`    | Build and verify the development, production, and Kubernetes API targets  |
| `make validate`            | Run Java, Testcontainers, image builds, Angular API, Kubernetes, and Terraform checks |
| `make validate-kind`       | Run the full in-cluster integration check using a local Kind cluster       |
| `make aws-preflight`       | Save AWS and Kubernetes plans and run read-only EKS checks                  |

Equivalent commands include `docker compose up -d --build --wait`, `docker compose down`, and `docker compose logs -f`. The destructive volume command is separate from normal shutdown.

## Troubleshooting

- **Port already in use:** change `AURONIX_DB_HOST_PORT`, `AURONIX_RABBITMQ_AMQP_PORT`, `AURONIX_RABBITMQ_MANAGEMENT_PORT`, `AURONIX_SERVER_PORT`, or `AURONIX_CLIENT_PORT` in `.env`. The client proxies `/api` to the internal server service at runtime.
- **Database credentials changed after the first boot:** PostgreSQL init scripts only run on a new data volume. Update the roles in PostgreSQL or intentionally run `make clean-local-volumes` before restarting; that command deletes local data.
- **Migration or server health failed:** inspect `docker compose logs db server` and `docker compose ps`. Flyway migrations run in the server during startup. The V1-only migration set is for fresh databases; do not try to resolve a Flyway history validation error by deleting or rewriting existing history.
- **Model publication failed:** confirm the server is healthy, the `fraud_model_versions` table exists, and the publisher role grants were applied. A same-version checksum mismatch is a hard failure and must be investigated; the bootstrap does not overwrite the registry candidate.
- **No model is active:** rerun `make fraud-model` and check server/database logs. Java keeps transfer requests out of settlement when no valid model is loaded.

For the standalone Python module, see [`models/README.md`](models/README.md). The server architecture and transfer lifecycle are documented in [`server/docs/en/application/README.md`](server/docs/en/application/README.md).

## AWS and Kubernetes infrastructure

Terraform is split into independent state roots under `infra/terraform/aws` and `infra/terraform/kubernetes`. The AWS stack provisions VPC public/private subnets, EKS managed nodes, ECR repositories, OIDC workload roles, the EBS CSI add-on, and IAM for the AWS Load Balancer Controller and External Secrets. The Kubernetes stack installs those add-ons and applies the Kustomize overlays for the client, Spring server, PostgreSQL, RabbitMQ, and Redis. Local, staging, and production overlays are kept under `k8s`; the Python fraud-model project remains an external one-shot CLI workflow.

Staging and production use independent S3 backend keys for each Terraform stack. Copy the matching `backend.ENV.hcl.example` and `environments/ENV.tfvars.example` files into ignored local files, configure the encrypted/versioned state bucket, and set non-secret values such as ECR image references, ingress host, ACM certificate ARN, and the Secrets Manager secret ARN. Put production database, RabbitMQ, and JWT values in AWS Secrets Manager before provisioning. Terraform stores only the secret ARN and IAM policy; External Secrets syncs the allowed properties to the namespace. Never place secret values in tfvars or Terraform-managed Kubernetes Secret values.

The deployment order is AWS/EKS, kube access, then Kubernetes. Review the infrastructure plans first, then make deliberate manual applies from an administrator workstation or VPC-connected runner. For example, after copying and configuring the ignored files:

```sh
terraform -chdir=infra/terraform/aws init -backend-config=backend.production.hcl
terraform -chdir=infra/terraform/aws plan -var-file=environments/production.tfvars -out=production.tfplan
# Review production.tfplan, then apply it manually when authorized.
aws eks update-kubeconfig --region us-east-1 --name auronix-production --alias auronix-production
terraform -chdir=infra/terraform/kubernetes init -backend-config=backend.production.hcl
terraform -chdir=infra/terraform/kubernetes plan -var-file=environments/production.tfvars -out=production-kubernetes.tfplan
# Review production-kubernetes.tfplan, then apply it manually when authorized.
```

`make aws-preflight` is a read-only connected check. Set `AURONIX_EXPECTED_AWS_ACCOUNT` to the exact 12-digit account, then it validates AWS identity and region, saves plans for both stacks, checks EKS access, and runs server-side dry-run and diff for the rendered environment configuration. It refuses plans with deletes or replacements. It requires a private network path to the EKS API; the EKS API and PostgreSQL are not public endpoints. Terraform applies are manual and are never run by GitHub Actions or validation scripts.

PostgreSQL and RabbitMQ each use a single StatefulSet replica with an encrypted gp3 EBS volume in AWS, `Retain` reclaim behavior, health probes, and resource bounds. This is persistent storage, not high availability. Redis is a single-replica ephemeral cache with persistence disabled; its contents are lost on replacement. A practical PostgreSQL recovery path is to run an authorized backup client inside the VPC, stream a custom-format `pg_dump` to a local protected file, upload it to a versioned S3 bucket with SSE-KMS, and regularly test restore into a new volume before switching service traffic. No automated backup scheduler or cross-AZ database failover is provisioned here.

The offline validation order is `make validate-terraform`, `make validate-k8s`, `make validate-angular`, then `make validate`; use `make validate-kind` for the disposable local integration cluster. The external Python CLI can reach the private database through an approved VPC runner, VPN, or SSM port-forward; do not expose the PostgreSQL Service or endpoint publicly. See [`server/docs/en/terraform/README.md`](server/docs/en/terraform/README.md) and [`server/docs/en/kubernetes/README.md`](server/docs/en/kubernetes/README.md) for details.
