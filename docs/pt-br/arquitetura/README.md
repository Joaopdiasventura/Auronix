# Arquitetura

## Visão Geral

Auronix é um backend Spring Boot em camadas. Controllers recebem requisições HTTP/SSE, services aplicam regras de negócio, repositories Spring Data persistem estado no PostgreSQL, a outbox transacional registra eventos de domínio no mesmo commit das mudanças de negócio, RabbitMQ transporta eventos, consumers idempotentes aplicam efeitos e Redis Pub/Sub distribui notificações realtime entre réplicas.

```mermaid
flowchart TD
    Client[Cliente] --> Controllers[Controllers REST e SSE]
    Controllers --> Services[Services de domínio]
    Services --> Repositories[Repositories Spring Data]
    Repositories --> Postgres[(PostgreSQL)]
    Services --> Outbox[(outbox_events)]
    Outbox --> Publisher[Publisher agendado da outbox]
    Publisher --> Rabbit[(RabbitMQ direct exchange)]
    Rabbit --> Consumers[Consumers RabbitMQ]
    Consumers --> Idempotency[(processed_events)]
    Consumers --> Services
    Consumers --> Notifications[Servico de notificação]
    Notifications --> Redis[(Redis Pub/Sub)]
    Redis --> Réplicas[Réplicas Auronix]
    Réplicas --> SSE[Emitters SSE locais]
    SSE --> Client
```

Os componentes de runtime e o job de modelo offline usam caminhos separados:

```mermaid
flowchart LR
    Browser[Navegador] -->|REST e SSE| Angular[Client Angular]
    Angular -->|Chamadas de API| Spring[API e consumers Spring Boot]
    Angular -->|Assertion WebAuthn vinculada à solicitação| Spring
    Spring <--> PostgreSQL[(PostgreSQL: estado financeiro, outbox, idempotência, registry)]
    Spring <--> RabbitMQ[(RabbitMQ: filas duráveis e eventos de domínio)]
    Spring <--> Redis[(Redis: metadata SSE e Pub/Sub)]
    RabbitMQ --> Spring
    Spring -->|SSE| Angular
    Python[CLI Python offline: gerar, validar, treinar, avaliar, publicar] -->|Candidato inativo / promoção| PostgreSQL
    PostgreSQL -->|Parâmetros ativos| Spring
```

A CLI Python roda como job explícito e limitado fora do Kubernetes; ela não calcula score de uma solicitação online. O Spring Boot valida os parâmetros ativos e faz a inferência em Java. Consumers RabbitMQ são projetados para entrega at-least-once com efeitos idempotentes, não entrega exactly-once. Redis Pub/Sub distribui notificações ao vivo entre réplicas, mas não guarda eventos para replay após desconexão; leituras HTTP do PostgreSQL são o caminho de recuperação.

## Fluxo de Transferencia

```mermaid
sequenceDiagram
    participant C as Cliente
    participant API as API Spring Boot
    participant PG as PostgreSQL
    participant OB as outbox_events
    participant PUB as Outbox publisher
    participant MQ as RabbitMQ
    participant CON as Consumer antifraude / transferência
    participant REDIS as Redis Pub/Sub
    participant SSE as Réplicas SSE
    C->>API: POST /transaction
    API->>PG: Valida solicitação e persiste PENDING_EVALUATION
    API->>OB: Persiste transfer.create na mesma transação
    PUB->>OB: Reivindica batch com FOR UPDATE SKIP LOCKED
    PUB->>MQ: Publica transfer.create
    MQ->>CON: Entrega mensagem
    alt Modelo indisponível
        CON->>PG: Define TECHNICAL_FAILURE e enfileira atualização
    else Modelo carregado
        CON->>PG: Lê modelo ativo e features do histórico de tentativas
        alt Score exige análise
            CON->>PG: Define UNDER_REVIEW e enfileira atualização na outbox
        else Score permite liquidação
            CON->>PG: Checa idempotência e bloqueia ambas as contas
            alt Saldo ou revalidação falha
                CON->>PG: Define REJECTED e enfileira atualização
            else Liquidação concluída
                CON->>PG: Revalida saldo, atualiza contas e grava ledger
                CON->>PG: Define COMPLETED e enfileira transaction.completed
            end
        end
    end
    PUB->>MQ: Publica notificação de conclusão ou estado
    MQ->>REDIS: Consumer publica notificação em Redis Pub/Sub
    REDIS->>SSE: Distribui às réplicas inscritas
    SSE-->>C: Emitter local envia evento quando conectado ali
```

Se o modelo não puder ser carregado, o pedido vai para `TECHNICAL_FAILURE`; ele nunca é aprovado automaticamente. Uma decisão de análise para antes da liquidação, e uma falha financeira é registrada como `REJECTED`. O client recebe estado sem score ou códigos internos. A outbox vincula mudanças PostgreSQL à intenção de publicar; RabbitMQ ainda pode redeliver se o processo falhar entre aceitar a mensagem e marcar a linha como publicada.

A ordenação determinística dos locks importa porque transferências concorrentes podem precisar do mesmo par de contas em direções opostas. Ordenar os IDs antes de adquirir locks `PESSIMISTIC_WRITE` faz transações concorrentes pedirem locks na mesma ordem, reduzindo ciclos previsíveis de deadlock. O saldo é checado novamente dentro da transação bloqueada porque a validação HTTP anterior pode ficar obsoleta antes da liquidação pelo consumer.

Quando o modelo envia uma solicitação para análise, o consumer assíncrono para antes da liquidação. O pagador autenticado pode consultar apenas a própria solicitação e iniciar o fluxo WebAuthn vinculado a ela:

```mermaid
sequenceDiagram
    participant C as Cliente Angular
    participant API as API Spring Boot
    participant PG as PostgreSQL
    participant OB as Outbox transacional
    participant PUB as Publisher da outbox
    participant MQ as RabbitMQ
    participant W as Worker de transferência
    participant REDIS as Redis Pub/Sub
    participant SSE as Registro SSE
    C->>API: GET /transaction/requests?status=UNDER_REVIEW
    API->>PG: Consulta por pagador autenticado, estado e data
    C->>API: POST opções WebAuthn da solicitação específica
    API->>PG: Persiste challenge aleatório, pagador, solicitação, fingerprint, expiração
    API-->>C: PublicKeyCredentialRequestOptions
    C->>C: navigator.credentials.get() exige verificação do usuário
    C->>API: POST assertion e id do challenge
    API->>PG: Bloqueia challenge, solicitação e credencial, depois valida estado e fingerprint atuais
    API->>PG: Consome challenge, grava auditoria e define AUTHORIZED_FOR_SETTLEMENT
    API->>OB: Enfileira atualização de estado e transfer.create na mesma transação
    PUB->>MQ: Publica evento de transferência autorizada
    MQ->>W: Entrega (at-least-once)
    W->>PG: Checa idempotência, depois revalida solicitação e bloqueia contas/saldo
    W->>PG: Persiste ledger e COMPLETED, ou estado de recusa/falha
    PUB->>MQ: Publica atualização de estado pela outbox
    MQ->>REDIS: Consumer de notificação publica atualização
    REDIS->>SSE: Distribui às réplicas inscritas
    SSE-->>C: Emitter local notifica cliente conectado
```

Cada challenge é de uso único, expira em três minutos e fica vinculado ao pagador e à fingerprint exata da transferência. Locks de linha e a transação da outbox funcionam entre réplicas do servidor. WebAuthn comprova user presence/verification somente para esta solicitação; o worker ainda revalida pagador, beneficiário, valor persistido, saldo disponível e estado. RabbitMQ continua at-least-once, e `processed_events` evita efeitos duplicados de liquidação. SSE apenas sinaliza atualização; o cliente recupera o estado atual por HTTP.

## Outbox Transacional

`OutboxService.enqueue` exige uma transação existente por `Propagation.MANDATORY`. Assim, a mudança de negócio e a linha de evento são confirmadas ou revertidas juntas no PostgreSQL. A aplicação não usa transação distribuída entre PostgreSQL e RabbitMQ.

Estados da outbox:

- `PENDING`: pronto para publicação quando `next_attempt_at` venceu.
- `PROCESSING`: reivindicado por um publisher. O claim define `next_attempt_at` cinco minutos no futuro para permitir retry de trabalho abandonado.
- `PUBLISHED`: envio RabbitMQ concluiu e `published_at` foi definido.

`OutboxPublisher` roda por fixed delay `app.outbox.publish-delay-ms`, default `1000` ms, e reivindica até `app.outbox.batch-size`, default `50`. A query seleciona linhas `PENDING` e `PROCESSING` expiradas, ordena por `created_at` e usa `FOR UPDATE SKIP LOCKED`, permitindo que múltiplas réplicas publiquem em paralelo sem reivindicar as mesmas linhas no mesmo batch. Em falha de envio, a linha volta para `PENDING`, `attempts` aumenta e a próxima tentativa usa backoff exponencial limitado a 300 segundos.

A outbox fornece consistência transacional entre estado de negócio e intenção de publicar. Ela não garante entrega única no RabbitMQ. Se RabbitMQ aceitar uma mensagem e o processo morrer antes de gravar `PUBLISHED`, o evento pode ser publicado novamente.

## Consumers Idempotentes

A entrega RabbitMQ é tratada como at-least-once. `IdempotentMessageService.process` insere `eventId` em `processed_events` usando `on conflict (event_id) do nothing`. A constraint única `uk_processed_events_event_id` garante um único insert bem-sucedido por evento.

O insert e o efeito de negócio rodam na mesma transação Spring. Se a action falha, a transação faz rollback e o registro de `eventId` também, permitindo retry em uma redelivery futura. Se a mesma mensagem chega de novo depois do sucesso, o insert afeta zero linhas, a action é pulada e `rabbitmq_duplicate_messages_total` é incrementada.

Isso não é exactly-once delivery. É entrega at-least-once com efeitos idempotentes para consumers que usam o wrapper compartilhado.

## Invariantes Financeiras

A validação de aplicação rejeita valor inválido de transferência, transferência para a própria conta, contas inexistentes e saldo insuficiente antes de enfileirar o evento. A transação de liquidação repete as checagens críticas enquanto segura os locks.

Invariantes declaradas no nivel PostgreSQL por check constraints JPA:

- `accounts.balance >= 0`.
- `ledger_transactions.amount > 0`.
- snapshots de saldo de origem/destino em `ledger_transactions` não negativos.
- `payment_requests.value > 0`.
- `payment_requests.expires_at > payment_requests.created_at`.

Validação de aplicação melhora feedback e evita trabalho desnecessário. Constraints de banco são a proteção final do estado persistido.

## Realtime entre Réplicas

```mermaid
flowchart TD
    MQ[RabbitMQ transaction.completed] --> Consumer[NotificationConsumer]
    Consumer --> Service[NotificationService]
    Service --> Redis[(Tópico Redis Pub/Sub auronix.realtime.notifications)]
    Redis --> A[Subscriber réplica A]
    Redis --> B[Subscriber réplica B]
    A --> EA[Emitters SSE locais]
    B --> EB[Emitters SSE locais]
```

Objetos `SseEmitter` nunca são compartilhados pelo Redis. Cada réplica mantém emitters ativos em memória local. `SseRegistryService` grava metadata de conexão no Redis com TTL de 30 minutos, e `NotificationService` publica payloads realtime no Redis Pub/Sub. Todas as réplicas inscritas recebem a mensagem; somente réplicas com emitters locais correspondentes enviam o evento SSE.

Redis Pub/Sub não é armazenamento durável com replay. Se um usuário estiver desconectado durante a publicação, o estado durável permanece no PostgreSQL e o cliente deve recuperar por leituras HTTP.

## Métricas de Confiabilidade

Counters Micrometer usados no código:

| Metrica | Incrementada por | Significado |
| --- | --- | --- |
| `outbox_published_total` | `OutboxPublisher` | Mensagens da outbox enviadas ao RabbitMQ e marcadas como publicadas |
| `outbox_publish_failures_total` | `OutboxPublisher` | Tentativas de envio ao RabbitMQ que falharam e foram reagendadas |
| `rabbitmq_messages_processed_total` | `IdempotentMessageService` | Mensagens cujo `eventId` foi visto pela primeira vez e cuja action concluiu |
| `rabbitmq_duplicate_messages_total` | `IdempotentMessageService` | Mensagens redelivered/duplicadas ignoradas pela idempotência |

O repositório configura os counters no código, mas não inclui Prometheus, Grafana ou dashboards.

## Modos de Falha

- Falha antes do commit PostgreSQL: mudança de negócio e linha da outbox fazem rollback juntas.
- Falha após commit e antes da publicação RabbitMQ: a linha da outbox permanece recuperável para um ciclo posterior.
- Falha após publicar no RabbitMQ e antes de marcar `PUBLISHED`: o evento pode ser republicado, e consumers idempotentes devem lidar com duplicatas.
- Redelivery RabbitMQ: consumers com `IdempotentMessageService` ignoram `eventId` já processado.
- Duas transferências concorrentes: lock pessimista determinístico e revalidação transacional de saldo protegem invariantes financeiras.
- Múltiplos publishers de outbox: `FOR UPDATE SKIP LOCKED` permite que réplicas reivindiquem linhas diferentes em paralelo.
- SSE conectado em outra réplica: Redis Pub/Sub transmite para todas as réplicas e a réplica que mantém o emitter local envia ao cliente.
- Reinício de Pod: shutdown graceful, probes Kubernetes, persistência da outbox e registros de idempotência reduzem perda de trabalho, mas notificações Redis Pub/Sub em voo continuam não duráveis.
