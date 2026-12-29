# Cliente Auronix

O client é a aplicação Angular 21 para navegador. `npm start` usa a URL da API local; o build de produção mantém a API pública existente; e o build Kubernetes usa `/api` com o proxy Nginx.

Neste diretório, execute `yarn install --frozen-lockfile`, `npm start`, `yarn lint`, `yarn test --watch=false` ou `yarn build`. O [README da raiz](../README.md) explica o setup local. A arquitetura frontend, as rotas, os contratos de API e as configurações estão na documentação canônica de [client application](../docs/pt-br/client-application.md); o índice completo está em [docs/pt-br](../docs/pt-br/README.md).
