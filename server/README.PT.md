# Auronix Server

Auronix Server é um backend Java 26 / Spring Boot 4.0.6 para usuários, contas, saldos, transferências assíncronas, cobranças e notificações de transações em tempo real. O repositório contém a aplicação, topologia local Docker Compose, manifests Kubernetes com overlays Kustomize, stacks Terraform, scripts de validação, testes automatizados e workflow GitHub Actions.

## Principais Tecnologias

- PostgreSQL para usuários, contas, ledger, cobranças, outbox transacional e registros de idempotência.
- RabbitMQ para eventos de domínio assíncronos: criação de transferência, conclusão de transação e expiração atrasada de cobrança.
- Redis para metadata de conexões SSE e fan-out entre réplicas via Pub/Sub.
- Transactional Outbox para publicar eventos depois do commit PostgreSQL sem chamar RabbitMQ diretamente na transação de negócio.
- Consumers RabbitMQ idempotentes usando `eventId` e constraint única em `processed_events`.
- Lock pessimista determinístico de contas durante a liquidação de transferências.
- Check constraints de banco para invariantes financeiras.
- Docker Compose para desenvolvimento local, Kind/Kustomize para validação Kubernetes, roots Terraform separadas para AWS e Kubernetes, e Testcontainers para integração PostgreSQL.

## Resumo da Arquitetura

```mermaid
flowchart TD
    Client[Cliente] -->|REST e SSE| API[Réplicas Auronix]
    API --> PG[(PostgreSQL)]
    API --> OB[(Outbox transacional)]
    OB --> Publisher[Outbox publisher]
    Publisher --> RMQ[(RabbitMQ)]
    RMQ --> Consumers[Consumers idempotentes]
    Consumers --> PG
    Consumers --> OB
    RMQ --> Notify[Notification consumer]
    Notify --> Redis[(Redis Pub/Sub)]
    Redis --> API
    API --> LocalSSE[Emitters SSE locais]
    LocalSSE --> Client
```

Uma solicitação de transferência é validada de forma síncrona e persistida como evento `transfer.create` na outbox, na mesma transação PostgreSQL. Um publisher agendado reivindica linhas publicáveis em batches com `FOR UPDATE SKIP LOCKED`, envia ao RabbitMQ e marca como publicado ou agenda retry com backoff. Consumers processam mensagens RabbitMQ em semântica at-least-once e tornam os efeitos idempotentes inserindo o `eventId` em `processed_events` na mesma transação do efeito de negócio.

Na liquidação, o consumer resolve as contas de origem e destino, bloqueia ambas com `PESSIMISTIC_WRITE` em ordem determinística por UUID, revalida saldo, atualiza saldos, grava o ledger e persiste um evento `transaction.completed` na outbox. As notificações de conclusão passam por RabbitMQ e depois Redis Pub/Sub para que todas as réplicas recebam a mensagem; somente a réplica que possui o `SseEmitter` local envia o evento SSE.

## Runtime e Infraestrutura

O [`compose.yaml`](../compose.yaml) na raiz do repositório é a topologia local de desenvolvimento. Ele inicia client, server, PostgreSQL, RabbitMQ para filas e Redis Pub/Sub para notificações, com health checks e persistência em volumes nomeados. `server/compose.yaml` permanece como include de compatibilidade. O primeiro setup e o bootstrap antifraude de execução única estão no [README da raiz](../README.md).

Kubernetes usa `k8s/base` e overlays `local`, `staging` e `production` como única fonte dos manifests. Todos incluem client, server, PostgreSQL, RabbitMQ e Redis. PostgreSQL e RabbitMQ têm uma réplica persistente na AWS; Redis é cache efêmero. O client de produção usa `/api` relativo e Nginx encaminha ao Service interno do servidor. AWS Secrets Manager alimenta External Secrets; valores de produção não são commitados nem armazenados no state Terraform.

Terraform é dividido em `infra/terraform/aws` (VPC, EKS, ECR, OIDC, EBS CSI e IAM dos controllers) e `infra/terraform/kubernetes` (charts add-on e workloads Kustomize). Aplique manualmente a root AWS primeiro, configure kube privado e então planeje/aplique a root Kubernetes. GitHub Actions só valida: não publica imagens nem faz deploy. O treinamento e publicação em `models/` continuam fora do Kubernetes.

## Documentação

A documentação detalhada está em [`docs/pt-br`](docs/pt-br/README.md):

- [Arquitetura](docs/pt-br/arquitetura/README.md)
- [Aplicação](docs/pt-br/aplicacao/README.md)
- [Infraestrutura](docs/pt-br/infraestrutura/README.md)
- [Kubernetes](docs/pt-br/kubernetes/README.md)
- [Terraform](docs/pt-br/terraform/README.md)
- [Configuração](docs/pt-br/configuracao/README.md)
- [Testes](docs/pt-br/testes/README.md)
- [CI/CD](docs/pt-br/ci-cd/README.md)
- [Operação](docs/pt-br/operacao/README.md)
- [Segurança](docs/pt-br/seguranca/README.md)
