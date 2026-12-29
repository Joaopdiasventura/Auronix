# Testing

## Application tests

The Spring module uses Maven, JUnit Jupiter, Mockito, AssertJ, MockMvc, and Testcontainers PostgreSQL. Run the Java suite with `cd server && ./mvnw test`. The focused PostgreSQL suite can be required with `bash server/scripts/validate-testcontainers.sh`; it fails if the test report is missing, empty, skipped, or has failures/errors.

The Angular client test and build are run in the root GitHub Actions workflow. The Python fraud-model tests remain in `models/` and do not depend on Kubernetes.

## Infrastructure checks

Kubernetes offline validation renders `local`, `staging`, and `production` using `kubectl kustomize`, checks that client, server, PostgreSQL, RabbitMQ, and Redis are present, checks that no model workload is rendered, and runs strict kubeconform (local executable or Docker fallback):

```sh
bash server/scripts/validate-k8s-offline.sh
```

Terraform validation runs formatting, backend-free initialization, validation, mocked-provider tests, and Trivy configuration scanning for both roots:

```sh
bash server/scripts/validate-terraform.sh
```

Kind integration builds and loads client/server images locally and exercises client-to-server routing, health probes, dependency connectivity, PVC binding and data retention during pod replacement, server rollout/rollback, and the absence of a training workload:

```sh
bash server/scripts/validate-k8s-kind.sh
```

The Kind script only targets a verified loopback `kind-NAME` context. It does not use the current context or AWS. For cloud-connected plans and server-side dry-run/diff, use `bash server/scripts/validate-aws.sh` only after the local validation sequence; that script is read-only.

## CI limits

GitHub Actions runs tests, local image builds, Kustomize rendering, Terraform format/validate/test, and Trivy. Workflows do not authenticate to AWS or external Kubernetes, publish images, upload build/workflow artifacts, or apply/destroy infrastructure.
