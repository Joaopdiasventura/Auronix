# Infrastructure overview

The AWS and Kubernetes infrastructure is managed by separate Terraform roots under `server/infra/terraform/aws` and `server/infra/terraform/kubernetes`. The AWS root provisions VPC/EKS, ECR, OIDC workload roles, EBS CSI, and IAM for the AWS Load Balancer Controller and External Secrets. The Kubernetes root installs the controller charts and applies Kustomize resources for client, server, PostgreSQL, RabbitMQ, and Redis.

The EKS API and all data services remain private. PostgreSQL and RabbitMQ use one persistent replica each; Redis is an ephemeral cache. There is no managed database HA or automated backup provisioned by these stacks. Use an in-VPC runner for the external fraud-model publisher and for encrypted/versioned PostgreSQL backups.

See [Terraform](../terraform/README.md), [Kubernetes](../kubernetes/README.md), and [Operations](../operations/README.md) for state setup, manual plan/apply order, access and recovery guidance. GitHub Actions and validation scripts do not deploy or mutate infrastructure.
