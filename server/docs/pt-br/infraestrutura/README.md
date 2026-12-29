# Visão geral da infraestrutura

Duas roots Terraform independentes em `infra/terraform/aws` e `infra/terraform/kubernetes` gerenciam a infraestrutura. A root AWS cria VPC/EKS, ECR, OIDC, EBS CSI e IAM para AWS Load Balancer Controller e External Secrets. A root Kubernetes instala os charts e aplica Kustomize para client, server, PostgreSQL, RabbitMQ e Redis.

O endpoint EKS e os serviços de dados permanecem privados. PostgreSQL e RabbitMQ têm uma réplica persistente cada; Redis é cache efêmero. Não há HA de banco gerenciado nem backup automático. Use runner na VPC para publicar o modelo Python e fazer backups PostgreSQL criptografados/versionados.

Os destinos Angular permanecem distintos: `npm start` usa o backend local diretamente em `http://localhost:8080`, o build de produção usa `https://api-auronix.joaopdias.dev.br` e a imagem Docker Kubernetes usa `/api`. O Nginx encaminha `/api` ao Service interno do servidor Kubernetes; o Ingress expõe somente o client.

Consulte [Terraform](../terraform/README.md), [Kubernetes](../kubernetes/README.md) e [Operação](../operacao/README.md) para estado, sequência de planos/aplicações manuais, acesso e recuperação. GitHub Actions e scripts de validação não fazem deploy nem alteram infraestrutura.
