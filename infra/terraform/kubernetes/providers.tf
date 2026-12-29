provider "aws" {
  region = var.aws_region
}

provider "kubectl" {
  config_path    = var.kubeconfig_path
  config_context = var.kubeconfig_context == "" ? null : var.kubeconfig_context
}

provider "helm" {
  kubernetes = {
    config_path    = var.kubeconfig_path
    config_context = var.kubeconfig_context == "" ? null : var.kubeconfig_context
  }
}

data "aws_eks_cluster" "target" {
  name = var.cluster_name
}
