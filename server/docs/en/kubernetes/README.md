# Kubernetes workloads

`k8s/base` and `k8s/overlays` are the only workload manifest source. Terraform's Kubernetes root renders these overlays; the offline and Kind checks use the same Kustomize tree. There is no parallel flat YAML deployment path.

The Kubernetes client image is built with Angular's named `kubernetes` configuration and embeds `/api`. The browser stays same-origin and Nginx proxies that path to the internal server Service. The separate Angular production build keeps the configured public production API URL, while `npm start` uses the local backend directly at `http://localhost:8080`.

## Components and network paths

- `client`: Angular static files served by Nginx, ClusterIP Service, probes, and bounded resources. It compiles the relative `/api` prefix. Nginx proxies `/api/*` to `auronix-server:8080`, disables response buffering for SSE, and is the only backend exposed by Ingress.
- `server`: Spring Boot Deployment, internal ClusterIP Service, startup/liveness/readiness probes, resource requests/limits, graceful termination, and HPA. Its `CLIENT_URLS` CORS origin is the environment's HTTPS ingress host.
- `postgres`: single-replica StatefulSet, headless internal Service, init SQL for the application role, health probes, resource bounds, and a PVC. The external model publisher uses a separately provisioned least-privilege role.
- `rabbitmq`: single-replica StatefulSet, headless internal Service, management and AMQP ports inside the cluster, health probes, resource bounds, and a PVC. The existing server exchange, queue, and binding contract is unchanged.
- `redis`: single-replica Deployment and internal Service. It is explicitly ephemeral: AOF and snapshots are disabled and storage is `emptyDir`.

The database, broker, and cache have no public Services or Ingress paths. PostgreSQL is not exposed for the Python training process; use a VPC runner, approved VPN, or SSM forwarding path for manual publication.

## Environments

- `local` has local-only placeholder credentials, local image names, one server/client replica, and static hostPath PVs for Kind. Compose uses its own named volumes and env file.
- `staging` has in-cluster stateful dependencies, encrypted gp3 PVCs, External Secrets resources, HTTPS ALB Ingress, and a smaller HPA range.
- `production` keeps the same in-cluster dependencies, encrypted gp3 PVCs, External Secrets resources, and HTTPS ALB Ingress. Terraform replaces the local image references with the supplied immutable ECR image references.

Kind hostPath volumes do not provide the ownership handling used by the AWS EBS CSI driver. The local overlay therefore runs a short, capability-limited init container to set RabbitMQ's hostPath directory owner, then runs RabbitMQ as UID 999. Staging and production do not use this local permission workaround.

Staging/production do not contain secret values. External Secrets reads the named runtime Secrets Manager JSON document using a service account with an IRSA role limited to that one secret. The model publisher credentials are not synchronized into Kubernetes. Configure a matching ACM certificate, DNS name, and role ARN in the ignored Terraform tfvars. External Secrets CRDs are installed by the pinned Helm release in the Kubernetes Terraform stack.

## Availability and recovery

PostgreSQL and RabbitMQ each have exactly one replica and one PVC. A `Retain` storage class protects the EBS volume from PVC deletion, but a node/AZ outage can make the service unavailable; this is not multi-AZ database or broker HA. Redis is disposable and loses cache contents when its pod is replaced. EBS volume snapshots and PostgreSQL backups are not automated by this stack.

For a practical backup, use an authorized runner inside the VPC to run a custom-format `pg_dump` as the database administrator, encrypt and upload the output to a versioned SSE-KMS S3 backup bucket, and restrict read/write access to the backup role. Test `pg_restore` into a fresh PVC/database on a regular schedule before moving traffic. Keep restore logs and verify Flyway and Hibernate startup. The infrastructure README includes the recommended operational path; this repository does not claim a backup RPO/RTO until the operator sets and tests the schedule.

## Local validation

Render and validate all environments offline:

```sh
bash server/scripts/validate-k8s-offline.sh
make validate-angular
```

Run the Kind integration suite:

```sh
bash server/scripts/validate-k8s-kind.sh
# Optional: retain a cluster created by the script.
bash server/scripts/validate-k8s-kind.sh --keep-cluster
# Explicitly delete a previously existing validation cluster at the end.
bash server/scripts/validate-k8s-kind.sh --destroy-cluster
```

The script builds/loads both application images locally, checks Nginx-to-Spring routing and health, verifies PostgreSQL/RabbitMQ/Redis reachability, checks PVCs and PostgreSQL data across pod replacement, tests Spring graceful shutdown and rollout rollback, and confirms there is no fraud-model workload. It derives `kind-NAME`, checks the API endpoint resolves to loopback, and uses that context explicitly for every kubectl command. It never reads or switches to the current cloud context.

The AWS preflight in [Terraform docs](../terraform/README.md) uses a temporary kubeconfig alias and is a read-only server-side dry-run/diff after the AWS and Kubernetes plan steps.
