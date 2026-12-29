module "eks" {
  source  = "terraform-aws-modules/eks/aws"
  version = "~> 20.0"

  cluster_name              = local.eks_config.cluster_name
  cluster_version           = local.eks_config.cluster_version
  cluster_service_ipv4_cidr = local.eks_config.cluster_service_ipv4_cidr
  enable_irsa               = true

  cluster_endpoint_public_access           = local.eks_config.cluster_endpoint_public_access
  cluster_endpoint_private_access          = local.eks_config.cluster_endpoint_private_access
  cluster_endpoint_public_access_cidrs     = local.eks_config.cluster_endpoint_public_access_cidrs
  enable_cluster_creator_admin_permissions = local.eks_config.enable_cluster_creator_admin_permissions

  vpc_id     = module.vpc.vpc_id
  subnet_ids = module.vpc.private_subnets

  node_security_group_enable_recommended_rules = local.eks_config.node_security_group_enable_recommended_rules
  node_security_group_additional_rules         = local.eks_config.node_security_group_additional_rules

  cluster_addons = local.eks_config.cluster_addons

  eks_managed_node_groups = {
    default = merge(
      local.eks_config.eks_managed_node_groups.default,
      {
        subnet_ids = module.vpc.private_subnets
      },
    )
  }
}

module "ebs_csi_irsa" {
  source  = "terraform-aws-modules/iam/aws//modules/iam-role-for-service-accounts-eks"
  version = "~> 5.0"

  role_name             = "${local.name}-ebs-csi"
  attach_ebs_csi_policy = true
  oidc_providers = {
    main = {
      provider_arn               = module.eks.oidc_provider_arn
      namespace_service_accounts = ["kube-system:ebs-csi-controller-sa"]
    }
  }
}

resource "aws_eks_addon" "ebs_csi_driver" {
  cluster_name                = module.eks.cluster_name
  addon_name                  = "aws-ebs-csi-driver"
  resolve_conflicts_on_create = "OVERWRITE"
  resolve_conflicts_on_update = "PRESERVE"
  service_account_role_arn    = module.ebs_csi_irsa.iam_role_arn

  depends_on = [module.eks]
}

data "aws_iam_policy_document" "load_balancer_controller_assume_role" {
  statement {
    effect  = "Allow"
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [module.eks.oidc_provider_arn]
    }
    condition {
      test     = "StringEquals"
      variable = "${local.oidc_issuer_host}:aud"
      values   = ["sts.amazonaws.com"]
    }
    condition {
      test     = "StringEquals"
      variable = "${local.oidc_issuer_host}:sub"
      values   = ["system:serviceaccount:kube-system:aws-load-balancer-controller"]
    }
  }
}

resource "aws_iam_role" "load_balancer_controller" {
  name               = "${local.name}-aws-load-balancer-controller"
  assume_role_policy = data.aws_iam_policy_document.load_balancer_controller_assume_role.json
}

resource "aws_iam_policy" "load_balancer_controller" {
  name        = "${local.name}-aws-load-balancer-controller"
  description = "AWS Load Balancer Controller v3.6.3 policy from its versioned upstream release."
  policy      = file("${path.module}/policies/aws-load-balancer-controller-v3.6.3.json")
}

resource "aws_iam_role_policy_attachment" "load_balancer_controller" {
  role       = aws_iam_role.load_balancer_controller.name
  policy_arn = aws_iam_policy.load_balancer_controller.arn
}

data "aws_iam_policy_document" "external_secrets_assume_role" {
  statement {
    effect  = "Allow"
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [module.eks.oidc_provider_arn]
    }
    condition {
      test     = "StringEquals"
      variable = "${local.oidc_issuer_host}:aud"
      values   = ["sts.amazonaws.com"]
    }
    condition {
      test     = "StringEquals"
      variable = "${local.oidc_issuer_host}:sub"
      values   = ["system:serviceaccount:auronix:external-secrets-reader"]
    }
  }
}

resource "aws_iam_role" "external_secrets_reader" {
  name               = "${local.name}-external-secrets-reader"
  assume_role_policy = data.aws_iam_policy_document.external_secrets_assume_role.json
}

data "aws_iam_policy_document" "external_secrets_read" {
  statement {
    effect    = "Allow"
    actions   = ["secretsmanager:DescribeSecret", "secretsmanager:GetSecretValue"]
    resources = [var.secrets_manager_secret_arn]
  }
}

resource "aws_iam_role_policy" "external_secrets_read" {
  name   = "read-runtime-secret"
  role   = aws_iam_role.external_secrets_reader.id
  policy = data.aws_iam_policy_document.external_secrets_read.json
}

resource "aws_ecr_repository" "client" {
  name                 = "auronix-client"
  image_tag_mutability = "IMMUTABLE"
  force_delete         = false
  image_scanning_configuration { scan_on_push = true }
  encryption_configuration { encryption_type = "AES256" }
}

resource "aws_ecr_repository" "server" {
  name                 = "auronix-server"
  image_tag_mutability = "IMMUTABLE"
  force_delete         = false
  image_scanning_configuration { scan_on_push = true }
  encryption_configuration { encryption_type = "AES256" }
}
