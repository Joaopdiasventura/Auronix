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

## Proteção CSRF

O Spring Security valida um token CSRF em toda requisição que altera estado, incluindo criação de conta, login, logout e gravações autenticadas. Essas rotas continuam disponíveis sem cookie de acesso quando necessário, mas nenhuma fica isenta da validação CSRF.

Antes do primeiro `POST`, `PUT`, `PATCH` ou `DELETE`, o Angular chama `GET /csrf` com credenciais. O servidor retorna `{ "token": "..." }` com `Cache-Control: no-store` e define um cookie separado `XSRF-TOKEN`. O cookie é HttpOnly e usa as configurações `COOKIE_SECURE` e `COOKIE_SAME_SITE`. O Angular envia o token retornado no header `X-XSRF-TOKEN` enquanto o navegador envia o cookie. Isso funciona com as URLs absolutas de API em desenvolvimento/produção e com a URL same-origin `/api` no Kubernetes. O cookie CSRF é separado do cookie HttpOnly `access_token`.

Após criação de conta, login, logout ou renovação do token em `GET /user`, o servidor limpa o cookie CSRF e o Angular descarta o token em memória. A próxima gravação busca um token novo. Mantenha SPA e API em HTTPS nos ambientes publicados e preserve a lista CORS atual, com origens exatas e credenciais habilitadas.

## Cadastro de Chave de Acesso

O cadastro de uma chave de acesso exige a senha atual da conta autenticada. O cliente a envia no corpo da requisição HTTPS para `POST /webauthn/registration/options`; o servidor a compara com o hash Argon2 antes de gerar ou salvar um challenge de cadastro. A senha em texto puro é usada somente nessa verificação, sem ser persistida ou registrada em logs. Uma senha incorreta retorna a mesma mensagem genérica de autenticação usada no login e não cria challenge. O cliente limpa a senha do estado do componente assim que envia a requisição de opções e em todos os resultados. O cliente não envia a senha quando a URL configurada da API não usa HTTPS. O comportamento de revogação de chaves permanece igual.

## Limites de Login e Criação de Conta

O servidor usa scripts Redis atômicos para que todas as réplicas compartilhem os mesmos contadores de janela fixa. Os limites são aplicados antes da verificação de senha, da consulta de usuário no login e do trabalho de criação de conta. O login é limitado pelo identificador da conta sem espaços nas pontas e em minúsculas, e pelo IP do cliente; a criação de conta é limitada pelo IP. As chaves no Redis contêm hashes SHA-256, não e-mails ou IPs em texto puro.

Defaults:

| Escopo | Limite | Janela |
| --- | ---: | --- |
| Login por identificador normalizado da conta | 5 tentativas | 15 minutos |
| Login por IP do cliente | 30 tentativas | 15 minutos |
| Criação de conta por IP do cliente | 10 tentativas | 1 hora |

Ao exceder o limite, o servidor retorna HTTP `429` e `Retry-After` em segundos. Falhas de login por usuário inexistente e por senha incorreta continuam genéricas, com o mesmo status e mensagem. Se o Redis não conseguir avaliar um limite, login e criação de conta falham de forma fechada com HTTP `503` e `Retry-After: 5`; a requisição não passa sem contador. Os timeouts de conexão e comando do Redis são de dois segundos por default para que uma falha não deixe essas requisições aguardando indefinidamente.

`X-Forwarded-For` é ignorado, a menos que o peer TCP imediato corresponda a uma CIDR configurada em `TRUSTED_PROXY_CIDRS`. Quando confiável, o resolvedor percorre a cadeia encaminhada do proxy mais próximo em direção ao cliente e para no primeiro endereço não confiável. O default é vazio, então é usado o peer da conexão. Configure somente as redes reais do proxy reverso; não use uma faixa pública ou ampla demais. Se o proxy não for configurado como confiável, as requisições podem compartilhar o endereço do proxy e cair no mesmo limite por IP.

## Secrets

O desenvolvimento local usa valores `.env` ignorados e placeholders exclusivos de ambiente local. Staging/produção armazenam valores no AWS Secrets Manager e sincronizam via External Secrets com uma role IRSA restrita ao ARN do segredo de runtime. Terraform recebe ARN/policy, não valores. Use segredo e role separados de menor privilégio para a CLI externa de publicação Python. Mantenha EKS, PostgreSQL, RabbitMQ e Redis privados; operadores usam VPC/VPN/SSM.

## Step-up WebAuthn

WebAuthn é uma prova adicional para uma única solicitação em `UNDER_REVIEW`; não é um método de login nem eleva a sessão geral. O servidor gera challenge criptograficamente aleatório e o persiste com validade de três minutos, pagador autenticado, id exato da solicitação e fingerprint imutável da transferência. O consumo do challenge, mudança de estado, auditoria e registros de outbox compartilham transações PostgreSQL e locks de linha entre instâncias. A biblioteca server da Yubico verifica estrutura, assinatura, origem, RP ID, propriedade da credencial e user verification obrigatória. Credencial revogada ou challenge expirado/reutilizado é rejeitado.

O servidor guarda somente IDs de credencial, chaves públicas COSE, user handles estáveis que não são e-mail, metadados de contador/backup e timestamps. Nunca armazene templates biométricos, PINs ou chaves privadas do autenticador. O navegador precisa de contexto seguro (HTTPS ou `localhost` no desenvolvimento). Configure `WEBAUTHN_ORIGINS` exato e `WEBAUTHN_RP_ID` correspondente; não permita portas ou subdomínios arbitrários. Sem passkey disponível, a transferência em revisão permanece bloqueada até o cadastro de uma credencial ou suporte; não há caminho alternativo de autorização.

A sessão JWT/cookie atual pode revogar chaves de acesso. O cadastro agora também exige a senha atual da conta. A revogação permanece igual e não solicita a senha atual.

## Considerações Operacionais

- Para deploys HTTPS, configure `COOKIE_SECURE=true`.
- Mantenha `CLIENT_URLS` limitado a origens de clientes confiáveis.
- Mantenha o Redis disponível para todas as réplicas do servidor; autenticação e criação de conta falham de forma fechada quando o armazenamento de limites está indisponível.
- Configure `TRUSTED_PROXY_CIDRS` somente com as redes do proxy que escreve `X-Forwarded-For`; com o default vazio, headers encaminhados são ignorados.
- Endpoints de health são públicos porque Kubernetes e checks de container precisam de acesso sem autenticação.
- PostgreSQL e RabbitMQ têm uma réplica; PVC não fornece HA nem backup automático. Mantenha backups PostgreSQL criptografados/versionados e teste restore com runner autorizado na VPC.
