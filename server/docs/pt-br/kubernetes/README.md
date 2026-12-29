# Workloads Kubernetes

`k8s/base` e `k8s/overlays` são a única fonte dos manifests. Terraform, validação offline e Kind usam o mesmo Kustomize. Não há uma segunda árvore plana de YAML.

A imagem do client Kubernetes é compilada com a configuração Angular nomeada `kubernetes` e inclui `/api`. O navegador permanece same-origin e o Nginx encaminha esse caminho ao Service interno do servidor. O build Angular de produção mantém a URL pública de API configurada; `npm start` usa diretamente o backend local em `http://localhost:8080`.

- `client`: Angular servido por Nginx, Service interno, probes e limites. Usa caminho relativo `/api`, encaminhado pelo Nginx a `auronix-server:8080`, sem buffering para SSE.
- `server`: Spring Boot, Service ClusterIP, probes de startup/liveness/readiness, limites, encerramento gracioso e HPA.
- `postgres`: StatefulSet de uma réplica com Service interno, inicialização das roles, probes e PVC.
- `rabbitmq`: StatefulSet de uma réplica, Service interno AMQP/management, probes e PVC.
- `redis`: Deployment de uma réplica, Service interno e `emptyDir`; AOF e snapshots desligados. Cache é descartável.

Volumes hostPath do Kind não aplicam o tratamento de proprietário do driver EBS CSI da AWS. Por isso, o overlay local usa um init container curto e limitado por capabilities para ajustar o proprietário do diretório hostPath do RabbitMQ e depois executa o RabbitMQ com UID 999. Staging e produção não usam esse ajuste local de permissões.

Staging e produção usam PVCs gp3 criptografados, ingress HTTPS ALB e External Secrets com role IRSA restrita a um segredo do AWS Secrets Manager. Valores de segredo não estão em Git nem no Terraform. Banco, broker e cache não têm Service público nem rota de Ingress. A CLI Python acessa PostgreSQL somente por runner VPC, VPN ou SSM.

PostgreSQL e RabbitMQ têm uma réplica: volume persistente não é HA. Uma indisponibilidade de node/AZ interrompe o serviço. Backup automático não é provisionado. Execute `pg_dump` autorizado a partir da VPC, guarde em S3 versionado com SSE-KMS e teste `pg_restore` em PVC novo. Redis perde dados ao substituir o pod.

Validação offline e Kind:

```sh
bash server/scripts/validate-k8s-offline.sh
make validate-angular
bash server/scripts/validate-k8s-kind.sh
bash server/scripts/validate-k8s-kind.sh --keep-cluster
bash server/scripts/validate-k8s-kind.sh --destroy-cluster
```

Kind só usa contexto `kind-NAME` com API loopback e mantém explícito esse contexto em cada chamada. O teste verifica client, proxy para server, dependências, PVC e persistência no PostgreSQL após substituir pod, probes, rollout/rollback e ausência de workload fraud-model. Não seleciona contexto AWS.
