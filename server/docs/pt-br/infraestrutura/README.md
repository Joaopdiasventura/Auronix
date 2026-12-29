# Infraestrutura

## Docker Compose Local

O [`compose.yaml`](../../../../compose.yaml) na raiz do repositório é a topologia local de desenvolvimento. Ele não representa a arquitetura de produção. `server/compose.yaml` inclui o arquivo da raiz para manter compatibilidade com os scripts locais existentes.

| Servico       | Imagem/origem                                    | Portas                     | Persistencia              | Health check                             |
| ------------- | ------------------------------------------------ | -------------------------- | ------------------------- | ---------------------------------------- |
| `client`      | build local de `client/Dockerfile`               | `4200:80`                  | nenhuma                   | resposta HTTP na porta `80`              |
| `server`      | build local de `server/Dockerfile`               | `8080:8080`                | nenhuma                   | TCP na porta configurada do server       |
| `db`          | `postgres:17-alpine`                             | `5432:5432`                | `auronix-local-postgres`  | `pg_isready`                             |
| `queue`       | `rabbitmq:4-management`                          | `5672:5672`, `15672:15672` | `auronix-local-rabbitmq`  | `rabbitmq-diagnostics ping` e porta AMQP |
| `cache`       | `redis:8-alpine`                                 | interno `6379`             | `auronix-local-redis`     | `redis-cli ping`                         |
| `fraud-model` | build local de `models/Dockerfile`, perfil tools | execução única             | bind mount `.local/fraud` | execução explícita da CLI                |

O server depende de `db`, `queue` e `cache` saudáveis; o client aguarda o server. Redis inicia com persistência AOF por `redis-server --appendonly yes`. A ferramenta antifraude fica fora da inicialização normal e roda somente quando solicitada. O README da raiz documenta variáveis e bootstrap do modelo.

URLs usadas pelo backend dentro da rede Compose:

- PostgreSQL: `jdbc:postgresql://db:5432/auronix`
- RabbitMQ: `amqp://queue:5672/`
- Redis: `redis://cache:6379`

## Imagem de Container

O `Dockerfile` usa build multi-stage:

1. Etapa de dependências `eclipse-temurin:26-jdk-jammy` com cache Maven.
2. Etapa de package com `./mvnw package -DskipTests`.
3. Extracao via Spring Boot layertools.
4. Runtime `eclipse-temurin:26-jre-jammy`.

A imagem final roda como usuário não-root `appuser`, expõe `8080` e inicia `org.springframework.boot.loader.launch.JarLauncher`.

## Topologias Kubernetes

Os manifests Kubernetes existem em duas formas:

- Base e overlays Kustomize em `k8s/base` e `k8s/overlays`.
- Manifests planos em `k8s/*.yaml`, consumidos por `infra/terraform/app`.

A validação local Kustomize inclui PostgreSQL, RabbitMQ e Redis no cluster. A produção Kustomize remove esses workloads de dependências e espera endpoints externos.

```mermaid
flowchart TD
    Local[Docker Compose local] --> LDeps[server db queue cache]
    Kind[Kubernetes local Kind] --> KDeps[server mais PostgreSQL RabbitMQ Redis in-cluster]
    Prod[Kubernetes/EKS produção] --> Server[Workloads Auronix]
    Server --> External[(Endpoints externos PostgreSQL RabbitMQ Redis)]
```

## AWS e Terraform

`infra/terraform/cluster` provisiona VPC e EKS na AWS. `infra/terraform/app` aplica recursos Kubernetes a partir do conjunto plano `k8s/*.yaml`. O Terraform atual não declara RDS/Aurora, Amazon MQ, ElastiCache ou equivalentes gerenciados de PostgreSQL/RabbitMQ/Redis.

## Limites Atuais

- Docker Compose é apenas local.
- Manifests Kubernetes de produção exigem endpoints externos de banco, broker e Redis.
- Terraform não provisiona PostgreSQL, RabbitMQ ou Redis gerenciados.
- Redis Pub/Sub é fan-out realtime, não armazenamento durável de notificações.
- Kind valida comportamento de workloads em cluster local descartável, mas não substitui validação em EKS.
