variable "aws_region" {
  description = "AWS region containing the EKS cluster and Secrets Manager secret."
  type        = string
  default     = "us-east-1"
}

variable "environment" {
  description = "Target application environment."
  type        = string
  default     = "staging"
  validation {
    condition     = contains(["staging", "production"], var.environment)
    error_message = "environment must be staging or production."
  }
}

variable "cluster_name" {
  description = "Existing EKS cluster name created by the AWS stack."
  type        = string
  default     = "auronix-staging"
}

variable "kubeconfig_path" {
  description = "Kubeconfig path configured for the target EKS cluster."
  type        = string
  default     = "~/.kube/config"
}

variable "kubeconfig_context" {
  description = "Explicit kubeconfig context; leave empty to use the configured current context."
  type        = string
  default     = ""
}

variable "client_image" {
  description = "Immutable ECR client image reference, ideally pinned by digest."
  type        = string
  validation {
    condition     = can(regex("^[0-9]{12}\\.dkr\\.ecr\\.[a-z0-9-]+\\.amazonaws\\.com/auronix-client(:[A-Za-z0-9_.-]+|@sha256:[a-f0-9]{64})$", var.client_image))
    error_message = "client_image must be an auronix-client image from ECR, pinned by immutable tag or digest."
  }
}

variable "server_image" {
  description = "Immutable ECR server image reference, ideally pinned by digest."
  type        = string
  validation {
    condition     = can(regex("^[0-9]{12}\\.dkr\\.ecr\\.[a-z0-9-]+\\.amazonaws\\.com/auronix-server(:[A-Za-z0-9_.-]+|@sha256:[a-f0-9]{64})$", var.server_image))
    error_message = "server_image must be an auronix-server image from ECR, pinned by immutable tag or digest."
  }
}

variable "ingress_host" {
  description = "DNS host routed to the public AWS Application Load Balancer."
  type        = string
  validation {
    condition     = can(regex("^[A-Za-z0-9.-]+$", var.ingress_host))
    error_message = "ingress_host must be a valid DNS host name."
  }
}

variable "certificate_arn" {
  description = "ACM certificate ARN matching ingress_host."
  type        = string
  validation {
    condition     = can(regex("^arn:[^:]+:acm:[^:]+:[0-9]{12}:certificate/.+", var.certificate_arn))
    error_message = "certificate_arn must be an ACM certificate ARN."
  }
}

variable "external_secrets_role_arn" {
  description = "IRSA role created by the AWS stack for reading one runtime secret."
  type        = string
  validation {
    condition     = can(regex("^arn:[^:]+:iam::[0-9]{12}:role/.+", var.external_secrets_role_arn))
    error_message = "external_secrets_role_arn must be an IAM role ARN."
  }
}

variable "load_balancer_controller_role_arn" {
  description = "IRSA role created by the AWS stack for AWS Load Balancer Controller."
  type        = string
  validation {
    condition     = can(regex("^arn:[^:]+:iam::[0-9]{12}:role/.+", var.load_balancer_controller_role_arn))
    error_message = "load_balancer_controller_role_arn must be an IAM role ARN."
  }
}

variable "secrets_manager_secret_name" {
  description = "Secrets Manager name containing the app/bootstrap keys for this environment."
  type        = string
  validation {
    condition     = trimspace(var.secrets_manager_secret_name) != ""
    error_message = "secrets_manager_secret_name must not be empty."
  }
}

variable "render_manifests" {
  description = "Render and manage Kustomize manifests. Set false only in provider-mocked Terraform tests."
  type        = bool
  default     = true
}
