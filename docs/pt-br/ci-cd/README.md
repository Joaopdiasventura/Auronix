# GitHub Actions, CI e segurança

O repositório possui um único workflow ativo em `.github/workflows/ci.yml`, executado em push, pull request e `workflow_dispatch` manual. Ele usa permissão somente de leitura no repositório e cancela execuções antigas da mesma branch ou pull request. Não autentica na AWS ou em Kubernetes, não publica imagens, não envia artefatos, não aplica Terraform e não faz deploy.

## Cobertura de validação

O workflow centralizado executa:

- Sync de dependências Python travadas em Python 3.13 e testes antifraude; depois faz build local do container de treinamento.
- Testes Maven com Java 25 e um teste de integração PostgreSQL Testcontainers obrigatório, que falha se o relatório estiver ausente, ignorado ou malsucedido.
- Lint, testes, verificações dos três destinos de API e build de produção Angular com Node 24.11.1 e Yarn 1.22.22.
- Builds locais das imagens server e client (sem push), render dos overlays Kubernetes e validação offline, além de format/init/validate/test Terraform e scan Trivy nas duas roots.

Os scripts ficam em `server/scripts`. Os alvos Make resolvem os caminhos a partir da raiz:

```sh
make validate-angular
make validate-k8s
make validate-terraform
make validate
make validate-kind # cluster local opt-in
```

A verificação Angular confirma que desenvolvimento usa `http://localhost:8080`, produção usa `https://api-auronix.joaopdias.dev.br` e Kubernetes usa `/api`. O Kind é opt-in e verifica que a API do contexto é loopback antes de usá-lo. Nenhum workload de treinamento é criado no Kubernetes.

## CI e fluxo manual de infraestrutura

```mermaid
flowchart TD
    Change[Push, pull request ou workflow_dispatch manual] --> CI[GitHub Actions: testes, builds locais, validação Kustomize e Terraform]
    CI --> Result[Somente resultado de validação]
    CI -. sem credenciais cloud, publicação, artefatos ou deploy .-> Blocked[Sem caminho de mutação de infraestrutura]

    Operator[Operador em workstation aprovada ou runner privado] --> Local[Executar validação local]
    Local --> Preflight[Preflight AWS somente leitura: identidade, planos, acesso EKS, dry-run e diff]
    Preflight --> Review[Revisar criações, atualizações, substituições e exclusões]
    Review -->|comando manual após revisão| AWSApply[Operador aplica plano AWS revisado]
    AWSApply --> KubeAccess[Configurar acesso privado ao EKS]
    KubeAccess --> KubePlan[Planejar stack Terraform Kubernetes]
    KubePlan --> KubeReview[Revisar plano Kubernetes]
    KubeReview -->|comando manual após revisão| KubeApply[Operador aplica plano Kubernetes revisado]
```

O preflight AWS é conectado, mas somente leitura, e deve ocorrer depois das verificações locais. Ele pode criar arquivos locais de plano, conferir conta AWS/acesso EKS e executar dry-run/diff server-side de Kubernetes; nunca aplica ou destrói recursos. Provisionar infraestrutura exige um comando manual do operador depois da revisão, conforme o [guia Terraform](../terraform/README.md). Não há workflow de deploy automático.

## Limites de segurança

Valores de produção ficam no AWS Secrets Manager. Terraform recebe ARNs e configura identidade de workload com escopo limitado; External Secrets sincroniza apenas os valores de runtime permitidos ao Kubernetes. A publicação Python permanece fora do Kubernetes e precisa de rota privada ao PostgreSQL, por exemplo runner na VPC ou acesso aprovado por VPN/SSM. Não coloque valores secretos no Git, em variáveis Terraform ou em Secrets Kubernetes gerados pelo Terraform. Consulte o [guia de segurança](../seguranca/README.md).
