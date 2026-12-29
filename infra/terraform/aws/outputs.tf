output "cluster_name" {
  description = "EKS cluster name."
  value       = module.eks.cluster_name
}

output "cluster_region" {
  description = "AWS region where the cluster was created."
  value       = var.aws_region
}

output "cluster_endpoint" {
  description = "EKS cluster API endpoint."
  value       = module.eks.cluster_endpoint
}

output "vpc_id" {
  description = "VPC ID used by the EKS cluster."
  value       = module.vpc.vpc_id
}

output "private_subnet_ids" {
  description = "Private subnet IDs associated with EKS nodes."
  value       = module.vpc.private_subnets
}

output "node_security_group_id" {
  description = "EKS node security group ID."
  value       = module.eks.node_security_group_id
}

output "kubeconfig_command" {
  description = "Command to configure kubectl for this cluster."
  value       = "aws eks update-kubeconfig --region ${var.aws_region} --name ${module.eks.cluster_name}"
}

output "client_ecr_repository_url" {
  description = "Immutable-tag ECR repository for the Angular client."
  value       = aws_ecr_repository.client.repository_url
}

output "server_ecr_repository_url" {
  description = "Immutable-tag ECR repository for the Spring Boot server."
  value       = aws_ecr_repository.server.repository_url
}

output "load_balancer_controller_role_arn" {
  description = "IRSA role ARN used by the AWS Load Balancer Controller."
  value       = aws_iam_role.load_balancer_controller.arn
}

output "external_secrets_role_arn" {
  description = "IRSA role ARN restricted to the configured Secrets Manager secret."
  value       = aws_iam_role.external_secrets_reader.arn
}

output "ebs_csi_role_arn" {
  description = "IRSA role ARN used by the EBS CSI driver for persistent volumes."
  value       = module.ebs_csi_irsa.iam_role_arn
}
