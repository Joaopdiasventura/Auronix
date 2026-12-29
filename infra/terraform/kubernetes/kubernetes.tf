data "external" "kustomize_manifests" {
  count   = var.render_manifests ? 1 : 0
  program = ["python3", "${path.module}/render/render_manifests.py"]
  query = {
    environment                 = var.environment
    aws_region                  = var.aws_region
    server_image                = var.server_image
    client_image                = var.client_image
    ingress_host                = var.ingress_host
    certificate_arn             = var.certificate_arn
    external_secrets_role_arn   = var.external_secrets_role_arn
    secrets_manager_secret_name = var.secrets_manager_secret_name
  }
}

locals {
  manifest_documents = var.render_manifests ? [
    for key in sort(keys(data.external.kustomize_manifests[0].result)) : yamldecode(data.external.kustomize_manifests[0].result[key])
  ] : []

  namespace_documents    = [for document in local.manifest_documents : document if document.kind == "Namespace"]
  application_documents  = [for document in local.manifest_documents : document if document.kind != "Namespace"]
  application_components = ["client", "server", "postgres", "rabbitmq", "redis"]
  namespace_document     = try(one(local.namespace_documents), null)
  application_manifest_map = {
    for document in local.application_documents :
    "${document.kind}_${try(document.metadata.namespace, "cluster")}_${document.metadata.name}" => document
  }
}

resource "kubectl_manifest" "namespace" {
  count     = local.namespace_document == null ? 0 : 1
  yaml_body = yamlencode(local.namespace_document)
}

resource "kubectl_manifest" "application" {
  for_each = local.application_manifest_map

  yaml_body       = yamlencode(each.value)
  validate_schema = false

  depends_on = [
    kubectl_manifest.namespace,
    helm_release.external_secrets,
    helm_release.aws_load_balancer_controller,
  ]
}

resource "helm_release" "external_secrets" {
  name             = "external-secrets"
  repository       = "https://charts.external-secrets.io"
  chart            = "external-secrets"
  version          = "3.0.0"
  namespace        = "external-secrets"
  create_namespace = true
  atomic           = true
  cleanup_on_fail  = true
  values = [yamlencode({
    installCRDs = true
    serviceAccount = {
      create = true
      name   = "external-secrets"
    }
  })]
}

resource "helm_release" "aws_load_balancer_controller" {
  name             = "aws-load-balancer-controller"
  repository       = "https://aws.github.io/eks-charts"
  chart            = "aws-load-balancer-controller"
  version          = "3.6.3"
  namespace        = "kube-system"
  create_namespace = false
  atomic           = true
  cleanup_on_fail  = true
  values = [yamlencode({
    clusterName = var.cluster_name
    region      = var.aws_region
    vpcId       = data.aws_eks_cluster.target.vpc_config[0].vpc_id
    serviceAccount = {
      create = true
      name   = "aws-load-balancer-controller"
      annotations = {
        "eks.amazonaws.com/role-arn" = var.load_balancer_controller_role_arn
      }
    }
  })]
}
