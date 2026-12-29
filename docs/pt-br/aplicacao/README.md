# Aplicação

## Estrutura do Projeto

O código da aplicação fica em `src/main/java/dev/joaopdias/auronix`.

- `config`: Spring Security, CORS, topologia RabbitMQ e configuração Redis Pub/Sub.
- `core.user`: cadastro, login, renovação de token, atualização de perfil, remoção, DTOs, entidade e repository.
- `core.account`: criação e consulta de conta, entidade JPA, DTO e repository com queries de lock pessimista.
- `core.transaction`: validação de transferência, liquidação assíncrona, entidade de ledger, eventos, producer baseado em outbox, consumer RabbitMQ, DTOs e repository.
- `core.webauthn`: cadastro e revogação de passkeys, challenges de uso único persistidos e verificação step-up vinculada à solicitação de transferência em revisão.
- `core.paymentrequest`: criação de cobrança, consulta ativa, evento de expiração atrasada, producer baseado em outbox, consumer RabbitMQ, entidade, DTOs e repository.
- `shared.outbox`: armazenamento transacional de eventos, claim, publicação, retry e criação de mensagens RabbitMQ.
- `shared.messaging`: tabela de eventos processados e wrapper de consumer idempotente.
- `shared.notification`: registro SSE, fan-out de notificação por Redis Pub/Sub, consumer RabbitMQ de notificação, controller e DTOs.
- `shared.security` e `shared.services`: autenticação JWT por cookie, principal, hash Argon2 e manipulação de JWT.

## Responsabilidades de Runtime

A API gerencia autenticação, consulta de contas, início de transferências, liquidação financeira assíncrona, ciclo de vida de cobranças e notificações de transação em tempo real. Valores monetários são representados como unidades menores inteiras nos DTOs e entidades observados.

## Endpoints

| Método | Caminho | Finalidade | Autenticação |
| --- | --- | --- | --- |
| `POST` | `/user` | Criar usuário, criar conta e definir cookie | Público |
| `POST` | `/user/login` | Autenticar e definir cookie | Público |
| `POST` | `/user/logout` | Limpar cookie | Público |
| `GET` | `/user` | Decodificar e renovar token, retornando usuário | Cookie |
| `PATCH` | `/user` | Atualizar usuário autenticado | Cookie |
| `DELETE` | `/user` | Remover usuário autenticado | Cookie |
| `GET` | `/account` | Retornar conta do usuário autenticado | Cookie |
| `GET` | `/account/email` | Retornar id da conta por e-mail via query parameter | Cookie |
| `POST` | `/transaction` | Validar e enfileirar criação de transferência | Cookie |
| `GET` | `/transaction` | Retornar transações paginadas do usuário autenticado | Cookie |
| `GET` | `/transaction/{id}` | Retornar uma transação visível ao usuário | Cookie |
| `GET` | `/transaction/request/{id}` | Retornar estado da solicitação de transferência do pagador proprietário | Cookie |
| `GET` | `/transaction/requests?status=UNDER_REVIEW&page=0&size=10` | Retornar, paginadas, as solicitações próprias que aguardam step-up | Cookie |
| `GET` | `/webauthn/credentials` | Listar passkeys ativas do usuário sem expor material de chave | Cookie |
| `POST` | `/webauthn/registration/options` | Iniciar cadastro de passkey para o usuário autenticado | Cookie |
| `POST` | `/webauthn/registration/verify` | Verificar e persistir a resposta de cadastro | Cookie |
| `DELETE` | `/webauthn/credentials/{credentialId}` | Revogar uma passkey pertencente ao usuário | Cookie |
| `POST` | `/transaction/request/{id}/webauthn/options` | Iniciar challenge com verificação do usuário vinculada a uma solicitação em revisão | Cookie |
| `POST` | `/transaction/request/{id}/webauthn/verify` | Verificar assertion e autorizar somente a solicitação indicada para liquidação | Cookie |
| `POST` | `/payment-request` | Criar cobrança | Cookie |
| `GET` | `/payment-request/{id}` | Retornar cobrança ativa | Cookie |
| `GET` | `/notifications/stream` | Abrir stream SSE de notificações | Cookie |
| `GET` | `/actuator/health` | Health agregado | Público |
| `GET` | `/actuator/health/liveness` | Liveness para container/Kubernetes quando probes estão habilitados | Público |
| `GET` | `/actuator/health/readiness` | Readiness com dependências configuradas quando probes estão habilitados | Público |

## Mensageria

RabbitMQ usa o direct exchange durável `auronix.transaction.exchange`.

| Fila | Routing key | Papel |
| --- | --- | --- |
| `auronix.transfer.create.queue` | `transfer.create` | Gatilho de liquidação assíncrona de transferência |
| `auronix.transaction.completed.queue` | `transaction.completed` | Gatilho de notificação de transação concluída |
| `auronix.payment-request.expiration.delay.queue` | `payment-request.expiration.delay` | Expiração atrasada de cobrança em dez minutos |
| `auronix.payment-request.expiration.queue` | `payment-request.expiration` | Limpeza de cobrança expirada |

Services de domínio não enviam mensagens RabbitMQ diretamente. Producers gravam linhas `OutboxEvent`, e o publisher agendado envia depois mensagens JSON com metadata `messageId`, `eventId`, `eventType` e `aggregateId`.

### Step-up para transferência em revisão

Somente solicitações em `UNDER_REVIEW` podem iniciar o fluxo WebAuthn. A identidade do pagador vem do principal autenticado; a API não aceita um ID de pagador vindo do cliente. Os challenges são gerados pela biblioteca mantida `java-webauthn-server` da Yubico, persistidos no PostgreSQL por três minutos e vinculados ao pagador, ao id exato da solicitação e a uma fingerprint SHA-256 do valor, da conta de origem e da conta de destino. A verificação confere a solicitação persistida, o estado atual, expiração e uso único, propriedade/revogação da credencial, assinatura WebAuthn, origem e RP ID exatos configurados, e exige user verification.

No sucesso, a API grava `AUTHORIZED_FOR_SETTLEMENT`, um registro de auditoria, uma notificação de estado sem dados internos e um novo evento de liquidação na outbox transacional dentro da mesma transação. O worker existente usa a mesma chave de idempotência e repete os locks das contas e a validação de saldo antes de concluir. WebAuthn não autoriza a sessão geral do usuário nem pula as validações de liquidação. A tabela armazena apenas IDs de credencial, chaves públicas COSE, user handles, contadores, flags de backup e timestamps; dados biométricos, PINs e chaves privadas nunca são armazenados.

O navegador precisa oferecer WebAuthn em contexto seguro: HTTPS em ambientes implantados ou `localhost` no desenvolvimento. `WEBAUTHN_RP_ID` deve ser o domínio do relying party e `WEBAUTHN_ORIGINS` deve listar origens exatas do navegador. Sem credencial cadastrada, a solicitação continua bloqueada; a interface encaminha à área de chaves de acesso do perfil e não oferece alternativa mais fraca.

## Decisões Técnicas Observadas

- Criação de usuário também cria uma conta.
- Criação de transferência faz validação síncrona e grava um evento `transfer.create` na outbox.
- Liquidação de transferência é assíncrona e revalida checagens financeiras críticas na transação do consumer.
- Contas usam JPA `@Version`; a liquidação também usa locks `PESSIMISTIC_WRITE` em ordem determinística de id da conta.
- Cobranças expiram por fila RabbitMQ atrasada e roteamento dead-letter.
- Emitters SSE são locais ao processo; Redis armazena metadata de conexão e distribui notificações realtime via Pub/Sub.
