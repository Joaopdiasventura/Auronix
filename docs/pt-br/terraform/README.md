# Terraform de infraestrutura

Há duas roots Terraform independentes. O Kustomize é a única fonte dos manifests da aplicação.

```text
infra/terraform/aws/          VPC, EKS, ECR, IAM/OIDC e EBS CSI
infra/terraform/kubernetes/   add-ons e workloads renderizados pelo Kustomize
k8s/base/                     client, server, PostgreSQL, RabbitMQ e Redis
k8s/overlays/{local,staging,production}/
```

O projeto `models/` continua fora do Kubernetes. Ele é executado manualmente como CLI Python para treinar e publicar o modelo no PostgreSQL privado.

A stack AWS provisiona sub-redes públicas/privadas, EKS com node groups gerenciados, repositórios ECR imutáveis, OIDC, EBS CSI, IAM do AWS Load Balancer Controller e uma role External Secrets limitada ao ARN de um segredo. A stack Kubernetes instala os charts versionados External Secrets e AWS Load Balancer Controller e aplica o overlay Kustomize com client, server, PostgreSQL, RabbitMQ e Redis.

O security group dos nodes mantém o tráfego de cluster, kubelet, DNS, webhooks e node-a-node necessário ao EKS. A saída é limitada ao CIDR da VPC, TCP 443 e UDP 123 para o endereço link-local do AWS Time Sync; pulls de imagens e APIs AWS passam pelo NAT. O ignore do Trivy suprime apenas AVD-AWS-0104 porque essa regra não considera a restrição da porta TCP 443.

Staging e produção usam chaves de estado S3 separadas para cada stack. O bucket de estado deve existir, usar criptografia e versionamento e permitir lockfile. Copie os exemplos `.backend.*.hcl.example` e `environments/*.tfvars.example` para arquivos locais ignorados. Nunca coloque valores de segredo em tfvars. Armazene credenciais de banco, RabbitMQ e JWT no AWS Secrets Manager. Terraform recebe apenas ARN e permissões; o operador External Secrets cria os Kubernetes Secrets. A CLI Python precisa de acesso privado por runner dentro da VPC, VPN ou SSM.

## Sequência manual

1. Crie de forma segura o segredo JSON no Secrets Manager e o bucket de estado criptografado/versionado.
2. Inicialize e revise o plano da stack AWS; aplique manualmente apenas depois da revisão e autorização.
3. Configure kubeconfig via rede privada do cluster.
4. Inicialize e revise o plano Kubernetes; aplique manualmente apenas depois da revisão.

Exemplo:

```sh
terraform -chdir=infra/terraform/aws init -backend-config=backend.staging.hcl
terraform -chdir=infra/terraform/aws plan -var-file=environments/staging.tfvars -out=staging.tfplan
# Depois da revisão: terraform -chdir=infra/terraform/aws apply staging.tfplan
aws eks update-kubeconfig --region us-east-1 --name auronix-staging --alias auronix-staging
terraform -chdir=infra/terraform/kubernetes init -backend-config=backend.staging.hcl
terraform -chdir=infra/terraform/kubernetes plan -var-file=environments/staging.tfvars -out=staging-kubernetes.tfplan
# Depois da revisão: terraform -chdir=infra/terraform/kubernetes apply staging-kubernetes.tfplan
```

O preflight `make aws-preflight` é somente leitura: exige a conta AWS esperada em `AURONIX_EXPECTED_AWS_ACCOUNT`, valida a identidade e a região, salva planos das duas stacks, informa criações/alterações/substituições/exclusões e falha diante de mudanças destrutivas. Em seguida executa dry-run server-side e diff do overlay renderizado. Não executa apply/destroy. O endpoint EKS é privado.

Execute a validação local antes do preflight AWS:

```sh
make validate-terraform
make validate-k8s
make validate-angular
make validate
make validate-kind
AURONIX_EXPECTED_AWS_ACCOUNT=123456789012 AURONIX_AWS_REGION=us-east-1 AURONIX_ENVIRONMENT=staging make aws-preflight
```

PostgreSQL e RabbitMQ usam uma réplica e PVC EBS gp3 criptografado com retenção. Isso preserva volume após substituição de Pod, mas não é HA e não gera backups automáticos. Redis usa `emptyDir`, sem AOF ou snapshots. Para PostgreSQL, use runner autorizado na VPC para gerar dump customizado, envie para S3 versionado com SSE-KMS e teste restore em um volume novo. O repositório não instala agendador de backup nem failover multi-AZ.

Validação local:

```sh
make validate-terraform
make validate-k8s
make validate-angular
make validate
make validate-kind
```
