output "namespace" {
  description = "Namespace managed for the Auronix workload."
  value       = "auronix"
}

output "application_components" {
  description = "The five in-cluster application components."
  value       = local.application_components
}

output "external_secrets_release" {
  description = "Helm release name that syncs runtime values from AWS Secrets Manager."
  value       = helm_release.external_secrets.name
}

output "load_balancer_controller_release" {
  description = "Helm release name that reconciles the application ALB ingress."
  value       = helm_release.aws_load_balancer_controller.name
}
