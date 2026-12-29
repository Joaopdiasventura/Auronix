# Documentação do Auronix Server

Esta documentação descreve o backend Auronix atual a partir da implementação do repositório. Código, manifests, scripts, stacks Terraform, testes e workflow GitHub Actions são a fonte de verdade.

## Comece por aqui

- [Arquitetura e consistência das transferências](arquitetura/README.md): outbox, fluxo assíncrono, idempotência, entrega RabbitMQ e limites do SSE.
- [Ciclo de vida do modelo antifraude](modelo-fraude.md): geração sintética, avaliação, publicação no registry e promoção.
- [Configuração local e testes](configuracao/README.md) e [matriz de testes](testes/README.md).
- [Visão geral de infraestrutura](infraestrutura/README.md), [Terraform](terraform/README.md), [Kubernetes](kubernetes/README.md) e [operação](operacao/README.md).
- [CI de validação e segurança](ci-cd/README.md) e [API da aplicação](aplicacao/README.md).
- [Arquitetura frontend e contrato de API Angular](client-application.md).

## Resumo do Projeto

Auronix é uma API Java 25 / Spring Boot 4.0.6 apoiada por PostgreSQL, RabbitMQ e Redis. O PostgreSQL é a fonte de verdade para estado financeiro, outbox transacional e registros de idempotência de eventos processados. RabbitMQ transporta eventos de domínio assíncronos. Redis é usado para metadata de conexões SSE e distribuição Pub/Sub entre réplicas.

Desenvolvimento local usa Docker Compose. Kubernetes é organizado com base Kustomize e overlays para local, staging e produção. Terraform é dividido em uma stack AWS/EKS e uma stack Kubernetes de workloads. Cada overlay inclui client, server, PostgreSQL, RabbitMQ e Redis; PostgreSQL e RabbitMQ usam uma réplica persistente e Redis é efêmero. Python continua como CLI externa de treinamento/publicação. GitHub Actions só valida e constrói imagens localmente.
