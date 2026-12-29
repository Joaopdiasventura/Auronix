locals {
  name = "${var.cluster_name}-${var.environment}"

  azs = slice(data.aws_availability_zones.available.names, 0, var.az_count)

  private_subnets = [
    for index in range(var.az_count) : cidrsubnet(var.vpc_cidr, 4, index)
  ]

  public_subnets = [
    for index in range(var.az_count) : cidrsubnet(var.vpc_cidr, 4, index + var.az_count)
  ]

  aws_tags = {
    Project     = var.cluster_name
    Environment = var.environment
    ManagedBy   = "terraform"
  }

  vpc_config = {
    name                 = local.name
    cidr                 = var.vpc_cidr
    azs                  = local.azs
    private_subnets      = local.private_subnets
    public_subnets       = local.public_subnets
    enable_dns_hostnames = true
    enable_dns_support   = true
    enable_nat_gateway   = true
    single_nat_gateway   = var.single_nat_gateway
    public_subnet_tags = {
      "kubernetes.io/role/elb"              = "1"
      "kubernetes.io/cluster/${local.name}" = "shared"
    }
    private_subnet_tags = {
      "kubernetes.io/role/internal-elb"     = "1"
      "kubernetes.io/cluster/${local.name}" = "shared"
    }
  }

  eks_config = {
    cluster_name                                 = local.name
    cluster_version                              = var.cluster_version
    cluster_service_ipv4_cidr                    = var.cluster_service_ipv4_cidr
    cluster_endpoint_public_access               = var.cluster_endpoint_public_access
    cluster_endpoint_private_access              = var.cluster_endpoint_private_access
    cluster_endpoint_public_access_cidrs         = var.cluster_endpoint_public_access_cidrs
    enable_cluster_creator_admin_permissions     = true
    node_security_group_enable_recommended_rules = false
    node_security_group_additional_rules = merge(var.node_security_group_additional_rules, {
      ingress_nodes_ephemeral = {
        description = "Node-to-node ephemeral TCP traffic"
        protocol    = "tcp"
        from_port   = 1025
        to_port     = 65535
        type        = "ingress"
        self        = true
      }
      ingress_cluster_4443_webhook = {
        description                   = "Cluster API to metrics webhook"
        protocol                      = "tcp"
        from_port                     = 4443
        to_port                       = 4443
        type                          = "ingress"
        source_cluster_security_group = true
      }
      ingress_cluster_6443_webhook = {
        description                   = "Cluster API to pod webhook"
        protocol                      = "tcp"
        from_port                     = 6443
        to_port                       = 6443
        type                          = "ingress"
        source_cluster_security_group = true
      }
      ingress_cluster_8443_webhook = {
        description                   = "Cluster API to Karpenter webhook"
        protocol                      = "tcp"
        from_port                     = 8443
        to_port                       = 8443
        type                          = "ingress"
        source_cluster_security_group = true
      }
      ingress_cluster_9443_webhook = {
        description                   = "Cluster API to load balancer webhook"
        protocol                      = "tcp"
        from_port                     = 9443
        to_port                       = 9443
        type                          = "ingress"
        source_cluster_security_group = true
      }
      egress_vpc = {
        description = "Node and pod traffic inside the VPC"
        protocol    = "-1"
        from_port   = 0
        to_port     = 0
        type        = "egress"
        cidr_blocks = [var.vpc_cidr]
      }
      egress_https = {
        description = "HTTPS to AWS APIs and container registries through NAT"
        protocol    = "tcp"
        from_port   = 443
        to_port     = 443
        type        = "egress"
        cidr_blocks = ["0.0.0.0/0"]
      }
      egress_ntp = {
        description = "AWS Time Sync link-local endpoint"
        protocol    = "udp"
        from_port   = 123
        to_port     = 123
        type        = "egress"
        cidr_blocks = ["169.254.169.123/32"]
      }
    })
    cluster_addons = {
      coredns = {
        most_recent = true
      }
      kube-proxy = {
        most_recent = true
      }
      vpc-cni = {
        most_recent = true
      }
      eks-pod-identity-agent = {
        most_recent = true
      }
    }
    eks_managed_node_groups = {
      default = {
        name           = "${local.name}-default"
        instance_types = var.node_instance_types
        min_size       = var.node_min_size
        max_size       = var.node_max_size
        desired_size   = var.node_desired_size
      }
    }
  }

  oidc_issuer_host = trimprefix(module.eks.cluster_oidc_issuer_url, "https://")
}
