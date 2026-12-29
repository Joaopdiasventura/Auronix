# Auronix Client

Versão em inglês: [client application](../en/client-application.md).

<a id="pt-top"></a>
## Sumário

- [Visão Geral do Projeto](#pt-visao-geral-do-projeto)
- [Arquitetura do Sistema](#pt-arquitetura-do-sistema)
- [Stack Tecnológica](#pt-stack-tecnologica)
- [Domínio e Conceitos Centrais](#pt-dominio-e-conceitos-centrais)
- [Detalhes de Implementação](#pt-detalhes-de-implementacao)
- [Decisões de Engenharia e Trade-offs](#pt-decisoes-de-engenharia--trade-offs)
- [Considerações de Performance](#pt-consideracoes-de-performance)
- [Considerações de Segurança](#pt-consideracoes-de-seguranca)
- [Escalabilidade e Confiabilidade](#pt-escalabilidade--confiabilidade)
- [Configuração de Desenvolvimento](#pt-configuracao-de-desenvolvimento)
- [Execução do Projeto](#pt-execucao-do-projeto)
- [Estratégia de Testes](#pt-estrategia-de-testes)
- [Observabilidade](#pt-observabilidade)
- [Referência de API](#pt-referencia-de-api)
- [Roadmap / Melhorias Futuras](#pt-roadmap--melhorias-futuras)
- [Versão em Inglês](../en/client-application.md)

<a id="pt-visao-geral-do-projeto"></a>
## Visão Geral do Projeto

O Auronix Client é um workspace financeiro baseado em navegador para titulares de conta autenticados. Ele concentra os fluxos do lado do cliente necessários para criar uma conta, restaurar uma sessão protegida, inspecionar saldo e atividade recente, emitir solicitações de pagamento, autorizar transferências e interagir com pontos de entrada de transferência entregues como links diretos ou QR codes.

Do ponto de vista arquitetural, a aplicação é uma aplicação de página única fatiada por feature que se comporta como um monólito frontend modular. Cada grupo de rotas possui uma fatia delimitada de comportamento, enquanto preocupações compartilhadas como estado de sessão, streaming de notificações, contratos DTO, utilitários de formatação e primitivas de UI permanecem centralizadas e reutilizáveis.

**Proposta central de valor**

- Unifica acesso à conta, autorização de transferência, emissão de solicitações de pagamento e fluxos com QR em um único cliente.
- Mantém o navegador como uma camada fina de orquestração enquanto o backend continua sendo a fonte da verdade para identidade, saldos, transferências e solicitações de pagamento.
- Prioriza feedback transacional rápido por meio de server-sent events, estado orientado por signals e estados explícitos de carregamento/erro/vazio.

**Casos de uso principais**

- Autenticar ou criar uma conta e restaurar a sessão a partir de um cookie emitido pelo servidor.
- Revisar o saldo da conta e uma janela recente de transferências a partir do dashboard ou do extrato paginado de transferências.
- Criar solicitações de pagamento, validar os detalhes da solicitação e convertê-las em autorizações de transferência bloqueadas.
- Aceitar destinos de transferência via e-mail, identificadores de solicitação, deep links ou leituras de QR.
- Receber atualizações em tempo real de saldo e status de transferência enquanto navega no workspace protegido.

<a id="pt-arquitetura-do-sistema"></a>
## Arquitetura do Sistema

O cliente é estruturado como uma SPA modular com grupos de rotas lazy-loaded apoiados por serviços orientados a recursos. O shell de nível superior é responsável pela navegação, pela apresentação sensível à sessão e pela orquestração de notificações; as páginas de feature permanecem enxutas e delegam transporte e persistência de estado aos serviços em `src/app/core/services`.

O estilo arquitetural é melhor descrito como uma **SPA fatiada por feature / monólito frontend modular**:

- **Unidade única de deployment**: uma aplicação Angular construída e servida como assets estáticos.
- **Limites modulares de rotas**: `user`, `transfer`, `payment-request` e `qr` são separados por meio de rotas lazy de feature.
- **Camada transversal compartilhada**: autenticação, transporte, formatação, componentes de UI reutilizáveis e contratos DTO vivem fora de grupos de rota individuais.

```mermaid
flowchart LR
  Browser[Sessão do Navegador]
  Router[Angular Router\npontos de entrada lazy de feature]
  Shell[Shell da Aplicação\nnavegação + saldo + notificações]
  Shared[UI compartilhada / utils / DTOs]
  Backend[(API Backend)]
  BrowserAPIs[APIs do Navegador\nNotificação / Câmera / Área de Transferência]

  Browser --> Router
  Router --> Shell
  Shell --> Home[Início / Dashboard]
  Shell --> Transfer[Feature de Transferência]
  Shell --> Payment[Feature de Solicitação de Pagamento]
  Shell --> Profile[Feature de Perfil]
  Shell --> QR[Feature de QR]
  Shell --> User[Feature de Usuário]

  Home --> Shared
  Transfer --> Shared
  Payment --> Shared
  Profile --> Shared
  QR --> Shared
  User --> Shared

  Transfer --> TransferSvc[TransferService]
  Payment --> PaymentSvc[PaymentRequestService]
  Profile --> UserSvc[UserService]
  User --> UserSvc
  Shell --> AuthSvc[AuthService]
  Shell --> NotificationSvc[NotificationService]
  QR --> QrSvc[QrService]

  TransferSvc --> Backend
  PaymentSvc --> Backend
  UserSvc --> Backend
  NotificationSvc --> Backend
  QrSvc --> BrowserAPIs
```

| Componente | Responsabilidade |
| --- | --- |
| Shell da aplicação | Navegação protegida, exibição de saldo, roteamento de notificações, fallback para notificações do navegador |
| Guard de auth + serviço de auth | Restauração de sessão, estado do usuário autenticado em memória, fluxo de redirecionamento para login |
| Serviços de recursos | Acesso HTTP a `/user`, `/account`, `/transaction`, `/payment-request` e `/notifications/stream` |
| Páginas de feature | Orquestração por rota para dashboard, perfil, transferência, solicitação de pagamento, exibição de QR e fluxos de auth |
| Camada compartilhada | Componentes de UI, estados skeleton, primitivas de entrada, formatação, parsing de chave de rota, DTOs |

<details>
<summary>Justificativa da arquitetura</summary>

Essa estrutura favorece uma entrega de baixo atrito para um domínio de cliente delimitado. Um framework global de estado adicionaria cerimônia sem benefício claro para o escopo atual, enquanto uma divisão em micro-frontends aumentaria a complexidade de deployment e runtime para fluxos que ainda compartilham um contexto transacional apertado, um shell de navegação comum e os mesmos contratos de backend.

</details>

<a id="pt-stack-tecnologica"></a>
## Stack Tecnológica

| Camada | Tecnologia | Papel no sistema | Por que essa escolha se encaixa na arquitetura atual |
| --- | --- | --- | --- |
| Framework de UI | Angular 21 com APIs standalone | Shell da aplicação, rotas, injeção de dependência, templates, componentes `OnPush` | Modelo forte de composição para UIs fatiadas por rota com DI embutida, primitivas prontas para hidratação e tooling maduro |
| Linguagem | TypeScript 5.9 em modo estrito | Correção em tempo de compilação e disciplina de DTOs | Ajuda a manter contratos de API explícitos e captura cedo erros entre template e serviços |
| Estado local e formulários | Angular signals e `@angular/forms/signals` | Estado de view sustentado por signals, estado derivado e validação de formulário | Menos cerimônia do que alternativas pesadas baseadas em store para uma SPA de porte médio com estado de interação majoritariamente local |
| Roteamento | Angular Router com `loadChildren` lazy | Segmentação de rotas por feature | Mantém os caminhos de transferência, QR, solicitação de pagamento e auth isolados e reduz a pressão sobre o bundle inicial |
| Transporte | Angular `HttpClient` com `withFetch()` e interceptor de requisição | Acesso REST com credenciais | Centraliza o comportamento HTTP sensível a cookies e usa o backend moderno baseado em fetch |
| Streaming de eventos | `EventSource` nativo | Notificações de transferência/saldo via server-sent events | Canal push unidirecional eficiente para atualizações de status sem gerenciamento de sessão WebSocket |
| Geração de QR | `qrcode` | Gera payloads de QR exibíveis e baixáveis | Caminho rápido para renderizar QR codes de entrada de transferência |
| Fallback de leitura de QR | `jsqr` + `BarcodeDetector` quando disponível | Decodificação de QR orientada por câmera | Aprimoramento progressivo: detector nativo do navegador primeiro, fallback via canvas em segundo |
| Estilização | SCSS | Estilização global e com escopo por componente | Suficiente para o modelo de componentes atual sem introduzir um runtime de CSS-in-JS |
| Testes | Vitest via builder de testes unitários do Angular | Testes de serviços, rotas, componentes e utilitários | Loop de feedback rápido e integração direta com Angular TestBed |
| Testes de acessibilidade | `axe-core` + `vitest-axe` | Verificações automatizadas de regressão de acessibilidade | Fornece asserções estruturais de acessibilidade diretamente em testes de componente |
| Gerenciamento de pacotes | Yarn 1.22 | Instalação de dependências e scripts | Alinha com o lockfile versionado e os scripts existentes |

<a id="pt-dominio-e-conceitos-centrais"></a>
## Domínio e Conceitos Centrais

| Conceito | Representação atual | Observações |
| --- | --- | --- |
| Usuário | modelo `User` | Identidade controlada pelo servidor, e-mail, nome de exibição, saldo e timestamps |
| Transferência | ledger `Transfer` e `TransferRequest` | A solicitação assíncrona possui estados de avaliação/análise/autorização para liquidação/recusa/conclusão/falha técnica; linhas do ledger representam transferências concluídas |
| Solicitação de pagamento | modelo `PaymentRequest` | Precursor da transferência que carrega um valor solicitado imutável e o usuário de origem |
| Chave de transferência | resultado de `resolveTransferKey()` | Mecanismo de entrada canonizado que aceita e-mail, UUID de solicitação ou link de primeira parte |
| Página de transações | `PageDto<Transfer>` | Navegação por páginas do Spring Data no histórico de transações |
| Evento de notificação | `NotificationStreamEvent` indexado por `NotificationEventType` | Sinal do backend em tempo real usado para atualizar saldo e views de transferência |

**Invariantes importantes**

- Valores monetários são tratados como unidades inteiras menores (`number` em centavos), não como strings monetárias em ponto flutuante.
- Um destino de transferência deve resolver para exatamente uma entrada canônica: e-mail ou identificador de solicitação de pagamento. Entradas mistas ou vazias são rejeitadas.
- URLs absolutas só são aceitas como chaves de transferência quando pertencem à origem atual; deep links cross-origin são tratados como inválidos.
- Transferências guiadas por solicitação de pagamento bloqueiam o valor solicitado e a identidade do beneficiário no cliente para evitar adulteração manual na etapa de autorização.
- Transferências para a própria conta são bloqueadas na UI tanto para direcionamento direto por e-mail quanto para solicitações de pagamento pertencentes ao usuário atual.
- O estado de sessão é efêmero no navegador e derivado do backend por meio de decodificação de sessão baseada em cookie; credenciais não são persistidas em `localStorage` nem `sessionStorage`.

```mermaid
flowchart TD
  Input["Entrada bruta de transferência"]
  Parse["resolveTransferKey()"]
  Url{"É uma URL de primeira parte?"}
  UrlType{"Tipo de URL"}
  Email{"E-mail válido?"}
  Request{"UUID de solicitação válido?"}
  Invalid["Rejeitar entrada"]
  CanonicalEmail["Destino canônico por e-mail"]
  CanonicalRequest["Destino canônico por solicitação de pagamento"]
  Authorization["Página de autorização de transferência"]

  Input --> Parse
  Parse --> Url

  Url -->|Sim| UrlType
  Url -->|Não| Email

  UrlType -->|URL de e-mail| CanonicalEmail
  UrlType -->|URL de solicitação| CanonicalRequest

  Email -->|Sim| CanonicalEmail
  Email -->|Não| Request
  Request -->|Sim| CanonicalRequest
  Request -->|Não| Invalid
  CanonicalEmail --> Authorization
  CanonicalRequest --> Authorization
```

<a id="pt-detalhes-de-implementacao"></a>
## Detalhes de Implementação

### Estrutura de pastas

```text
src/
  app/
    core/
      enums/
      guards/
      models/
      services/
    features/
      home-page/
      payment-request/
      profile-page/
      qr/
      transfer/
      user/
    shared/
      components/
      dto/
      utils/
      view-models/
  main.ts
  styles.scss
public/
  favicon.ico
  icon.png
  icon.svg
angular.json
package.json
```

### Superfície de rotas

| Rota | Modelo de acesso | Finalidade |
| --- | --- | --- |
| `/` | Protegida | Dashboard com saldo, métricas e janela recente de transferências |
| `/profile` | Protegida | Gerenciamento de perfil e logout |
| `/user/login` | Pública | Criação de sessão por credenciais |
| `/user/create` | Pública | Criação de conta |
| `/transfer` | Protegida | Extrato de transferências paginado |
| `/transfer/key` | Protegida | Resolução manual ou por deep link do destino da transferência |
| `/transfer/scan` | Protegida | Ingestão de QR orientada por câmera |
| `/transfer/create` | Protegida | Autorização e envio da transferência |
| `/transfer/request/:id` | Protegida | Estado de avaliação e liquidação da solicitação |
| `/transfer/review` | Protegida | Solicitações próprias paginadas que aguardam step-up WebAuthn |
| `/transfer/review/:requestId` | Protegida | Detalhes da revisão e autorização WebAuthn vinculada à solicitação |
| `/transfer/:id` | Protegida | Detalhe da transação liquidada no ledger |
| `/payment-request/create` | Protegida | Emissão e compartilhamento de solicitação de pagamento |
| `/payment-request/:id` | Protegida | Validação/detalhes da solicitação de pagamento |
| `/qr` | Protegida | Exibição de QR para payloads de conta ou solicitação de pagamento |

### Padrões importantes de implementação

| Padrão | Onde aparece | Por que importa |
| --- | --- | --- |
| Componentes standalone + `OnPush` | Em páginas de feature e componentes compartilhados | Mantém o registro de componentes local e a detecção de mudanças previsível |
| Estado de view sustentado por signals | Páginas de feature, `AuthService`, consumidores de `ToastService` | Minimiza a sincronização imperativa entre resultados assíncronos e templates |
| Serviços orientados a recursos | `UserService`, `TransferService`, `PaymentRequestService` | Mantém as preocupações de transporte isoladas da orquestração por rota |
| Roteamento lazy por feature | `app.routes.ts` e arquivos de rota por feature | Reduz o escopo do bundle inicial e mantém as features evoluíveis de forma independente |
| Estados explícitos de página | Variantes skeleton, empty, success, info e danger | Preserva a clareza da UX em fluxos transacionais assíncronos |
| Tipagem de transporte guiada por DTO | `shared/dto/**` e `core/models/**` | Documenta em código os contratos de backend consumidos, não apenas em prosa |

### Fluxo de dados e ciclo de vida da requisição

1. Uma página pública de autenticação ou uma rota protegida é requisitada.
2. `AuthGuard` verifica a sessão em memória e, quando necessário, chama `UserService.decodeToken()` para restaurá-la a partir do backend.
3. A página de destino carrega dados de domínio por meio de um serviço orientado a recursos e expõe o resultado por meio de signals.
4. O shell assina `NotificationService.connect()` e atualiza o saldo ou dispara recarregamentos direcionados quando eventos de notificação chegam.
5. Formatadores compartilhados e primitivas de UI renderizam uma interface transacional estável com estados explícitos de vazio/carregamento/erro.

```mermaid
sequenceDiagram
  participant U as Usuário
  participant K as Chave de Transferência / Página de Criação
  participant T as TransferService
  participant API as API Backend
  participant SSE as Stream de Notificações
  participant A as Shell da Aplicação

  U->>K: Envia e-mail, ID de solicitação, deep link ou payload de QR
  K->>K: Canoniza o destino com resolveTransferKey()
  K->>API: GET /account/email?email=... ou GET /payment-request/:id
  API-->>K: Detalhes da conta de destino ou da solicitação de pagamento
  U->>K: Confirma a transferência
  K->>T: create({ payeeAccountId, amount })
  T->>API: POST /transaction
  API-->>K: ID e estado inicial da solicitação
  K-->>U: Navega para /transfer/request/:id
  API-->>SSE: transaction.completed / transfer.request.updated
  SSE-->>A: Mensagem do EventSource
  A->>A: Atualiza saldo e dispara toast/notificação do navegador
  A->>API: Atualiza views afetadas do dashboard ou de detalhe
```

<a id="pt-decisoes-de-engenharia--trade-offs"></a>
## Decisões de Engenharia e Trade-offs

| Decisão | Benefício | Custo / trade-off |
| --- | --- | --- |
| Signals em vez de um framework global de estado | Menos cerimônia, raciocínio local, superfície de API menor | Coordenação entre features continua manual e orientada a eventos, não centralmente modelada |
| Páginas de feature enxutas mais serviços de transporte | Responsabilidade pelas requisições fácil de rastrear e bons pontos de teste | Padrões repetidos de inscrição/tratamento de erro podem surgir sem abstrações de query de nível mais alto |
| Autenticação por cookie com decodificação no servidor | Evita armazenamento de token no navegador e mantém autoridade de sessão no backend | Exige configuração coordenada de cookies, CORS e deployment no servidor |
| SSE para notificações | Atualizações em tempo real eficientes e unidirecionais | Menos flexível que canais full-duplex e atualmente sem estratégia explícita de reconnect no cliente |
| Histórico por página Spring Data | Requisições familiares com page/size/sort | Novas inserções concorrentes podem mudar limites entre leituras |
| Configurações nomeadas de API Angular | Desenvolvimento local, API de produção existente ou rota same-origin Kubernetes | Nginx precisa do `API_UPSTREAM` correto no runtime |
| `BarcodeDetector` mais fallback com `jsqr` | Melhor esforço de suporte por câmera entre navegadores | Adiciona avisos de otimização CommonJS e algum overhead de decodificação em tempo de execução |

<details>
<summary>Alternativas e por que elas não são a forma atual</summary>

- **NgRx ou uma store de cliente maior**: justificável para fluxos mais amplos entre páginas, atualizações otimistas ou filas offline, mas atualmente é mais pesada do que a superfície de estado da aplicação.
- **Paginação por offset**: mais simples de raciocinar, mas mais fraca em extratos ativos, em que novas transferências podem deslocar a janela entre requisições.
- **WebSockets**: melhores para fluxos bidirecionais, mas desnecessários para o stream de notificações unidirecional atual.
- **Arquivos de ambiente em runtime**: não são necessários para a origem da API; o navegador usa `/api` e Nginx escolhe o upstream no início do container.
- **Leitura de QR puramente nativa do navegador**: ainda não é portável o suficiente porque a disponibilidade de `BarcodeDetector` varia.

</details>

<a id="pt-consideracoes-de-performance"></a>
## Considerações de Performance

A postura-alvo é uma SPA de baixa latência em que o navegador mantém apenas o estado mínimo necessário para a interação, enquanto o estado financeiro autoritativo permanece no lado do servidor. A implementação atual já se alinha a essa direção de várias maneiras importantes.

| Preocupação | Postura atual | Implicação operacional |
| --- | --- | --- |
| Tamanho da carga inicial | Rotas de feature são lazy-loaded | Os caminhos de transferência, QR, solicitação de pagamento e auth não chegam todos ao bundle inicial |
| Atualizações de view | Signals + detecção de mudanças `OnPush` | As atualizações permanecem restritas aos signals afetados em vez de invalidar amplamente os templates |
| Navegação no histórico de transferências | Contrato de API com page/size/sort | Limites podem mudar entre páginas quando há novas inserções concorrentes |
| Atualização em tempo real | Refreshes orientados por SSE em vez de polling | Reduz o churn de requisições ao mesmo tempo em que mantém as views de saldo/status responsivas |
| Cache | Intencionalmente raso e em memória | Mantém baixo o risco de estado financeiro obsoleto, mas aumenta buscas repetidas entre sessões |
| Leitura por câmera | Detector do navegador primeiro, fallback com `jsqr` em segundo | Preserva a compatibilidade ao custo de trabalho adicional de CPU no modo de fallback |
| Otimização de build | O build de produção passa com avisos CommonJS para `qrcode` e `jsqr` | A otimização do bundle ainda pode melhorar com a migração para bibliotecas de QR compatíveis com ESM |

**Expectativas de performance voltadas ao backend**

- `/transaction` usa page, size e sort do Spring Data; a query deve ter índices alinhados à ordenação e aos filtros por conta pagadora/beneficiária.
- `/transaction/{id}`, `/transaction/request/{id}`, `/payment-request/{id}` e `/account/email` devem permanecer buscas diretas.
- O fan-out de notificações deve ser eficiente o suficiente para que o cliente não recaia em polling ativo.

<a id="pt-consideracoes-de-seguranca"></a>
## Considerações de Segurança

O deployment em produção deve tratar o cliente como um participante de borda não confiável e manter as decisões de autorização no backend. O frontend atual já segue vários padrões positivos do ponto de vista de segurança, mas alguns controles permanecem dependentes do deployment ou do servidor por desenho.

| Área | Comportamento atual do cliente | Postura esperada em produção |
| --- | --- | --- |
| Autenticação | Chamadas REST são forçadas a `withCredentials`; a restauração de sessão acontece por meio da decodificação de `GET /user` | O backend deve aplicar cookies seguros, `HttpOnly` e corretamente delimitados |
| Persistência de sessão | Nenhum token é armazenado em `localStorage` / `sessionStorage` | Preservar a autoridade da sessão no servidor e evitar armazenamento de segredo no lado do cliente |
| Autorização | Rotas protegidas exigem uma sessão ativa ou restaurável | O backend permanece como a fonte da verdade para todas as verificações de acesso |
| Validação de entrada | E-mail, IDs de solicitação de pagamento, valores e chaves de transferência são validados antes do envio | O backend deve revalidar todos os dados enviados pelo cliente |
| Segurança de QR/deep link | URLs absolutas cross-origin são rejeitadas durante a resolução da chave | Limita confiança acidental em payloads externos de transferência |
| Permissão de notificação | A permissão do navegador é solicitada apenas quando necessário | Minimiza prompts de permissão desnecessários |
| Canal SSE | Consumido via `EventSource` nativo | Mais simples e mais seguro quando frontend e backend são implantados sob uma estratégia compatível de origem/sessão |

**Notas de segurança**

- O cliente chama `/api` na mesma origem. Nginx encaminha ao servidor e mantém SSE sem buffering, deixando cookies e CORS na mesma origem do navegador.
- Proteção contra CSRF, flags de cookie, regras de CORS e rate limiting continuam sendo preocupações do backend/deployment. O servidor controla decisões antifraude, autorização da solicitação e validações finais de liquidação; o cliente não aprova uma solicitação em revisão alterando estado de UI.
- O cliente previne cenários óbvios de auto-pagamento, mas a aplicação transacional final deve permanecer no lado do servidor.

### Solicitações em revisão e WebAuthn

A área Transferências mantém `/transfer` como extrato liquidado e adiciona a aba **Em revisão** para solicitações `UNDER_REVIEW` do próprio pagador. A lista é paginada, mostra destinatário/valor/timestamps/estado e recarrega ao receber o SSE existente `transfer.request.updated`. Ao abrir uma linha, a interface mostra valor e destinatário antes do aviso de risco em destaque. Não exibe score antifraude, limiar, valores de features nem códigos internos.

O usuário inicia a cerimônia no navegador de forma intencional. O cliente solicita primeiro um challenge vinculado à solicitação, chama a API nativa `navigator.credentials.get()` e envia a assertion serializada ao servidor. O cadastro de passkey no Perfil usa `navigator.credentials.create()`; as credenciais podem ser revogadas ali. Campos ArrayBuffer são codificados em base64url para JSON e as opções recebidas são decodificadas antes da chamada ao navegador. Navegador/contexto inseguro, cancelamento, credencial ausente, challenge expirado e rejeição do servidor aparecem como estados bloqueados/erro. Não existe botão de fallback. Somente o backend altera o estado para autorizado e inicia a liquidação.

<a id="pt-escalabilidade--confiabilidade"></a>
## Escalabilidade e Confiabilidade

O próprio build de frontend é stateless e escala horizontalmente como assets estáticos. A confiabilidade, portanto, depende menos da replicação do cliente e mais de contratos previsíveis de backend, estado limitado no navegador e degradação graciosa quando capacidades opcionais não estão disponíveis.

| Aspecto | Comportamento atual | Impacto em confiabilidade |
| --- | --- | --- |
| Deployment estático | O build do Angular gera assets estáticos em `dist/auronix/browser/` | Distribuição fácil por CDN ou edge |
| Bootstrap de sessão | O guard consegue restaurar a sessão durante a navegação | Reduz falhas duras após refresh ou deep links diretos |
| Tratamento de notificações | O shell atualiza o saldo e faz fallback de notificações do navegador para toast in-app | Preserva feedback ao usuário mesmo quando APIs da plataforma não estão disponíveis |
| Captura por câmera | Usa o detector nativo do navegador quando disponível e fallback de decodificação de QR caso contrário | Mantém a funcionalidade em uma matriz mais ampla de navegadores/dispositivos |
| Controle de corrida de requisições | O fluxo de criação de transferência ignora respostas de destino obsoletas após mudanças de rota | Evita que resultados assíncronos fora de ordem corrompam o estado ativo do formulário |
| Estados de falha | Estados dedicados de erro, vazio, info e skeleton nas principais páginas | Degrada de forma previsível sob latência ou erros de backend |

<a id="pt-configuracao-de-desenvolvimento"></a>
## Configuração de Desenvolvimento

### Pré-requisitos

| Ferramenta | Versão verificada | Observações |
| --- | --- | --- |
| Node.js | `24.11.1` | A verificação local foi executada com esta versão |
| Yarn | `1.22.22` | Corresponde ao `packageManager` e ao lockfile |
| Angular CLI | `21.2.11` | Resolvido pelo lockfile Yarn versionado |

### Configuração local

1. Inicie o backend Spring Boot local e suas dependências PostgreSQL, RabbitMQ e Redis.
2. Instale as dependências do client.
3. Inicie o servidor de desenvolvimento Angular, que chama diretamente o backend em `http://localhost:8080`.
4. Autentique-se em `/user/login` ou crie uma nova conta em `/user/create`.

```bash
# Na raiz do repositório:
# Configure o .env da raiz a partir de .env.example, conforme o README principal.
docker compose up -d --build --wait db queue cache server

# Em outro terminal:
cd client
yarn install --frozen-lockfile
npm start
```

### Ambiente e configuração

O Angular tem três destinos de API explícitos. Cada serviço mantém seu caminho de recurso (como `/user`, `/transaction`, `/payment-request` ou `/notifications/stream`) e o acrescenta à URL base selecionada. As rotas do backend não mudam.

| Destino | Configuração de build | URL base da API | Uso |
| --- | --- | --- | --- |
| Desenvolvimento | `development` | `http://localhost:8080` | `npm start` / `ng serve` na máquina de desenvolvimento |
| Produção | `production` | `https://api-auronix.joaopdias.dev.br` | `yarn build` ou `yarn build --configuration=production` |
| Kubernetes | `kubernetes` | `/api` | Imagem Docker atrás do Nginx/Ingress Kubernetes |

As imagens do client para Kubernetes e Compose compilam somente o caminho same-origin `/api`. O Nginx resolve `API_UPSTREAM` quando o container inicia e encaminha `/api/...` ao Service interno do servidor. O Compose define `server:<porta configurada>`; no Kubernetes, o valor vem do ConfigMap `auronix-config`. Somente o client é exposto pelo Ingress público Kubernetes.

Se o nome do Service interno mudar, atualize o valor runtime `API_UPSTREAM`. No Compose local, o padrão é:

```json
API_UPSTREAM=server:8080
```

## Execução do Projeto

| Objetivo | Comando | Resultado |
| --- | --- | --- |
| Iniciar um servidor local de desenvolvimento | `npm start` | Executa `ng serve` usando a configuração de build de desenvolvimento |
| Build contínuo durante o desenvolvimento | `yarn watch` | Executa `ng build --watch --configuration development` |
| Produzir um build de produção | `yarn build` | Usa `https://api-auronix.joaopdias.dev.br` |
| Produzir um build Kubernetes | `yarn build --configuration=kubernetes` | Compila o caminho same-origin `/api` |
| Executar a suíte de testes | `yarn test --watch=false` | Executa a suíte versionada de Vitest em modo sem watch |

Para deployment em produção, este repositório atualmente fornece apenas o build de frontend. O fluxo esperado é:

```bash
yarn install
yarn build --configuration=production
```

O build Angular de produção mantém o endpoint de API de produção existente. O Dockerfile usa a configuração Kubernetes separada para o Nginx encaminhar `/api` internamente. `make validate-angular` compila as três configurações e verifica que cada bundle contém apenas sua URL base de API.

<a id="pt-estrategia-de-testes"></a>
## Estratégia de Testes

O repositório atualmente enfatiza feedback rápido por meio de testes unitários e em nível de componente, em vez de automação end-to-end dirigida por navegador.

| Camada de teste | Cobertura atual | Ferramentas |
| --- | --- | --- |
| Configuração de rotas | Proteção por guard e registro lazy de rotas | Angular TestBed + Vitest |
| Serviços | Contratos de transporte de recursos, estado de auth, utilitários de QR, parsing de SSE | Angular TestBed + Vitest |
| Páginas de feature | Validação de formulário, estados assíncronos, navegação, tratamento de erro | Angular TestBed + Vitest |
| Componentes compartilhados | Lógica de renderização e comportamento contratual de UI | Angular TestBed + Vitest |
| Acessibilidade | Asserções representativas de axe em páginas/componentes | `axe-core` + `vitest-axe` |

Execute `yarn test --watch=false` para rodar a suíte atual e `make validate-angular` na raiz para compilar e verificar os três destinos de API.

<a id="pt-observabilidade"></a>
## Observabilidade

O modelo de observabilidade pretendido para este cliente é operacionalmente leve: expor o estado de domínio com clareza ao usuário, tornar falhas assíncronas explícitas durante o desenvolvimento e deixar a agregação autoritativa de telemetria para ferramentas em nível de plataforma quando ela existir.

| Camada | Sinal atual | O que fornece |
| --- | --- | --- |
| Tempo de build | TypeScript estrito, budgets do Angular, verificação local de build | Detecção precoce de deriva de tipos e bundles superdimensionados |
| Tempo de teste | Vitest + asserções de acessibilidade | Detecção de regressão para comportamento, contratos de rota e semântica de UI |
| UX em runtime | Skeletons, estados vazios, erros inline, notificações toast, notificações do navegador | Feedback visível ao usuário para carregamento, falha e transições de status em segundo plano |
| Eventos de domínio | Stream SSE de notificações | Atualizações em tempo real do ciclo de vida de transferências e do saldo |

<a id="pt-referencia-de-api"></a>

## Referência de API

O client usa as rotas abaixo. Os detalhes do contrato backend estão no [guia da aplicação](aplicacao/README.md); os serviços acrescentam seus caminhos à URL base escolhida pela configuração Angular.

| Endpoint | Método | Uso |
| --- | --- | --- |
| /user | POST | Criar conta |
| /user/login | POST | Iniciar sessão |
| /user/logout | POST | Encerrar sessão |
| /user | GET, PATCH, DELETE | Ler, atualizar ou excluir o usuário atual |
| /account | GET | Ler a conta atual |
| /account/email?email=... | GET | Resolver a conta beneficiária |
| /transaction | POST | Criar solicitação assíncrona de transferência |
| /transaction | GET | Ler lista paginada de transações |
| /transaction/{id} | GET | Ler transação liquidada |
| /transaction/request/{id} | GET | Ler o estado de uma solicitação |
| /transaction/requests?status=UNDER_REVIEW&page=0&size=10 | GET | Ler as solicitações em revisão do usuário atual |
| /webauthn/credentials | GET | Listar passkeys ativas |
| /webauthn/registration/options | POST | Iniciar cadastro de passkey |
| /webauthn/registration/verify | POST | Concluir cadastro de passkey |
| /webauthn/credentials/{credentialId} | DELETE | Revogar passkey própria |
| /transaction/request/{id}/webauthn/options | POST | Criar challenge step-up vinculado à solicitação |
| /transaction/request/{id}/webauthn/verify | POST | Verificar assertion e autorizar a solicitação |
| /payment-request | POST | Criar cobrança |
| /payment-request/{id} | GET | Ler cobrança |
| /notifications/stream | GET (SSE) | Receber eventos de transferência e estado |

O client envia CreateTransferDto com payeeAccountId e amount, ambos em unidades monetárias menores inteiras. A resposta contém id, estado, valor, nome/e-mail do destinatário, createdAt e updatedAt. Os estados incluem PENDING_EVALUATION, UNDER_REVIEW, AUTHORIZED_FOR_SETTLEMENT, REJECTED, COMPLETED e TECHNICAL_FAILURE. O endpoint de estado não revela score, limiar, versão ativa do modelo ou códigos internos.

A listagem de transações usa parâmetros Spring Data page, size e sort. Um ledger Transfer contém resumos das contas pagadora/beneficiária, valor, snapshots de saldos antes/depois e createdAt. Uma cobrança contém id, value, resumo da conta e createdAt.

### Contrato do stream de notificações

O client assina os eventos SSE transaction.completed e transfer.request.updated. O segundo contém requestId, estado, updatedAt e type; a aplicação relê a solicitação via HTTP. SSE sinaliza atualizações, mas não fornece replay durável: depois de uma desconexão, consulte o endpoint HTTP para obter o estado atual.
