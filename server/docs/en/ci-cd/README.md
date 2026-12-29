# CI validation

The repository workflows are validation-only. They run Python/Java/client tests, build local images for checks, render Kubernetes configuration, validate/test Terraform, and scan Terraform configuration. They do not authenticate to AWS or a Kubernetes cluster, push images, upload workflow artifacts, apply infrastructure, or deploy workloads.

The Terraform and offline Kubernetes checks are Bash scripts under `server/scripts`:

```sh
bash server/scripts/validate-k8s-offline.sh
bash server/scripts/validate-terraform.sh
```

`server/.github/workflows/main.yml` validates the server plus the two infrastructure roots. The root `.github/workflows/ci.yml` validates the Python module, Java/PostgreSQL tests, Angular client, and infrastructure. AWS plans and Kind integration remain explicit developer-run preflights; only the AWS preflight may contact AWS/EKS, and it is read-only.
