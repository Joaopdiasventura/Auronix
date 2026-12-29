mock_provider "aws" {}
mock_provider "helm" {}
mock_provider "kubectl" {}

override_data {
  target = data.aws_eks_cluster.target
  values = {
    vpc_config = [{ vpc_id = "vpc-auronix-test" }]
  }
}

run "application_stack_keeps_all_workloads_in_cluster" {
  command = plan

  variables {
    environment                       = "production"
    cluster_name                      = "auronix-production"
    aws_region                        = "us-east-1"
    client_image                      = "123456789012.dkr.ecr.us-east-1.amazonaws.com/auronix-client:sha-abc"
    server_image                      = "123456789012.dkr.ecr.us-east-1.amazonaws.com/auronix-server:sha-abc"
    ingress_host                      = "app.example.test"
    certificate_arn                   = "arn:aws:acm:us-east-1:123456789012:certificate/test"
    external_secrets_role_arn         = "arn:aws:iam::123456789012:role/auronix-production-external-secrets-reader"
    load_balancer_controller_role_arn = "arn:aws:iam::123456789012:role/auronix-production-aws-load-balancer-controller"
    secrets_manager_secret_name       = "auronix/production/runtime"
    render_manifests                  = false
  }

  assert {
    condition     = local.application_components == ["client", "server", "postgres", "rabbitmq", "redis"]
    error_message = "All five requested workloads must stay in Kubernetes."
  }

  assert {
    condition     = helm_release.external_secrets.version == "3.0.0" && helm_release.aws_load_balancer_controller.version == "3.6.3"
    error_message = "Kubernetes add-on chart versions must remain explicitly pinned."
  }
}

run "invalid_environment_is_rejected" {
  command = plan

  variables {
    environment                       = "qa"
    client_image                      = "123456789012.dkr.ecr.us-east-1.amazonaws.com/auronix-client:sha-abc"
    server_image                      = "123456789012.dkr.ecr.us-east-1.amazonaws.com/auronix-server:sha-abc"
    ingress_host                      = "app.example.test"
    certificate_arn                   = "arn:aws:acm:us-east-1:123456789012:certificate/test"
    external_secrets_role_arn         = "arn:aws:iam::123456789012:role/reader"
    load_balancer_controller_role_arn = "arn:aws:iam::123456789012:role/lbc"
    secrets_manager_secret_name       = "auronix/runtime"
    render_manifests                  = false
  }

  expect_failures = [var.environment]
}
