# Operação e validação

## Compose local

Na raiz, `make up` inicia cliente, servidor, PostgreSQL, RabbitMQ e Redis. O Nginx do cliente usa `/api` e encaminha ao serviço interno do servidor. `make down` para os containers e mantém os volumes. `make clean-local-volumes` remove os dados locais e deve ser usado somente de forma deliberada.

```sh
bash server/scripts/validate-local.sh
```

O script inicia o Compose, aguarda saúde do banco, broker, cache, servidor e cliente, testa probes e proxy da API e executa testes/package Maven. Não remove volumes.

## Validação local de infraestrutura

```sh
make validate-terraform
make validate-k8s
make validate
make validate-kind
```

Os scripts Bash localizam o repositório a partir do próprio arquivo. Terraform executa fmt, init sem backend, validate, test e Trivy. Kubernetes renderiza e valida overlays local/staging/production. Kind testa imagens locais, serviços, proxy, PVC, persistência, rollout e rollback, sem usar contexto AWS.

`make validate-kind` cria ou reutiliza apenas o contexto local `kind-auronix-validation`. O script confirma que a API resolve para loopback e usa o contexto explicitamente. Por padrão apaga somente um cluster que ele próprio criou; `--keep-cluster` mantém o novo cluster e `--destroy-cluster` remove explicitamente o cluster nomeado.

## Preflight AWS

Depois das verificações locais, configure os backend/tfvars ignorados e use um runner na VPC ou caminho VPN/SSM:

```sh
AURONIX_EXPECTED_AWS_ACCOUNT=123456789012 AURONIX_AWS_REGION=us-east-1 AURONIX_ENVIRONMENT=staging make aws-preflight
```

O preflight exige a conta AWS esperada, verifica identidade e região, cria planos salvos para as duas stacks, informa create/update/replace/delete, falha diante de mudança destrutiva, verifica acesso EKS e executa dry-run server-side/diff do overlay renderizado. É somente leitura. Não executa apply nem destroy, e não torna público o endpoint EKS ou PostgreSQL.

## Persistência

PostgreSQL e RabbitMQ são StatefulSets de uma réplica com PVC EBS retido; isso não fornece HA. Redis usa armazenamento temporário e perde o cache ao substituir o Pod. Para backup, execute `pg_dump` por runner autorizado dentro da VPC, envie o arquivo para S3 versionado com SSE-KMS e teste restore em PVC novo. O repositório não provisiona scheduler de backup. O treinamento Python continua manual fora do Kubernetes e exige rota privada ao banco.
