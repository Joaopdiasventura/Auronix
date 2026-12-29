# Segurança

## Autenticação

A autenticação é baseada em um cookie HttpOnly chamado `access_token`. Criação de usuário e login criam um JWT e definem o cookie. Logout limpa o cookie. `GET /user` decodifica o token atual e emite um cookie renovado.

JWTs são assinados com HMAC SHA-256 usando `JWT_SECRET`. O payload inclui subject, issued-at e timestamps de expiração. Senhas são armazenadas com hash pelos defaults do password encoder Argon2 do Spring Security.

## Autorização

O Spring Security permite:

- `/actuator/health`
- `/actuator/health/**`, incluindo grupos de liveness e readiness
- `POST /user`
- `POST /user/login`
- `POST /user/logout`
- todas as requisições `OPTIONS`

Todas as demais rotas exigem autenticação pelo filtro JWT.

## Cookies e CORS

O cookie de autenticação é HttpOnly, usa path `/` e é configurável por:

- `COOKIE_SECURE`
- `COOKIE_SAME_SITE`

As origens CORS são configuradas por `CLIENT_URLS`, separadas por ponto e vírgula. Os métodos configurados são `GET`, `POST`, `PUT`, `PATCH`, `DELETE` e `OPTIONS`; credenciais são permitidas; os headers expostos são `Authorization` e `Content-Disposition`.

## Secrets

O desenvolvimento local usa valores `.env` ignorados e placeholders exclusivos de ambiente local. Staging/produção armazenam valores no AWS Secrets Manager e sincronizam via External Secrets com uma role IRSA restrita ao ARN do segredo de runtime. Terraform recebe ARN/policy, não valores. Use segredo e role separados de menor privilégio para a CLI externa de publicação Python. Mantenha EKS, PostgreSQL, RabbitMQ e Redis privados; operadores usam VPC/VPN/SSM.

## Step-up WebAuthn

WebAuthn é uma prova adicional para uma única solicitação em `UNDER_REVIEW`; não é um método de login nem eleva a sessão geral. O servidor gera challenge criptograficamente aleatório e o persiste com validade de três minutos, pagador autenticado, id exato da solicitação e fingerprint imutável da transferência. O consumo do challenge, mudança de estado, auditoria e registros de outbox compartilham transações PostgreSQL e locks de linha entre instâncias. A biblioteca server da Yubico verifica estrutura, assinatura, origem, RP ID, propriedade da credencial e user verification obrigatória. Credencial revogada ou challenge expirado/reutilizado é rejeitado.

O servidor guarda somente IDs de credencial, chaves públicas COSE, user handles estáveis que não são e-mail, metadados de contador/backup e timestamps. Nunca armazene templates biométricos, PINs ou chaves privadas do autenticador. O navegador precisa de contexto seguro (HTTPS ou `localhost` no desenvolvimento). Configure `WEBAUTHN_ORIGINS` exato e `WEBAUTHN_RP_ID` correspondente; não permita portas ou subdomínios arbitrários. Sem passkey disponível, a transferência em revisão permanece bloqueada até o cadastro de uma credencial ou suporte; não há caminho alternativo de autorização.

A sessão JWT/cookie observada atualmente pode cadastrar ou revogar passkeys. O projeto ainda não implementa uma cerimônia separada de reautenticação recente por senha ou passkey existente para gerenciar credenciais; políticas de recuperação de conta e gerenciamento de credenciais devem ser avaliadas antes de uma implantação ampla.

## Considerações Operacionais

- CSRF está desabilitado na configuração Spring Security observada.
- Para deploys HTTPS, configure `COOKIE_SECURE=true`.
- Mantenha `CLIENT_URLS` limitado a origens de clientes confiáveis.
- Endpoints de health são públicos porque Kubernetes e checks de container precisam de acesso sem autenticação.
- PostgreSQL e RabbitMQ têm uma réplica; PVC não fornece HA nem backup automático. Mantenha backups PostgreSQL criptografados/versionados e teste restore com runner autorizado na VPC.
