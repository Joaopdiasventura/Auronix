# Auronix

Auronix is a monorepo for a financial application: an Angular client, a Spring Boot API, PostgreSQL, RabbitMQ, Redis, and an offline Python fraud-model training job. The server owns financial decisions and scoring; Python trains and publishes model parameters but does not serve online predictions.

Read this page as the project entry point. The detailed documentation is available in [English](docs/en/README.md) and [Brazilian Portuguese](docs/pt-br/README.md).

## Components

- [`client/`](client/): Angular 21 browser application.
- [`server/`](server/): Java 25 / Spring Boot API and asynchronous workers.
- [`models/`](models/): offline synthetic data, validation, training, evaluation, and model publication CLI.
- [`infra/terraform/`](infra/terraform/) and [`k8s/`](k8s/): independent AWS/Kubernetes infrastructure stacks and workload configuration.

## Prerequisites

For the local application stack, install Git, Bash, Docker Engine or Docker Desktop with the Compose v2 plugin (2.20+), and GNU Make (optional). Compose builds the runtime containers.

For source checks, use JDK 25, Node.js 24 LTS, Yarn 1.22.22, and Python 3.13. Infrastructure validation also uses Terraform 1.17.3, kubectl 1.36.8, Trivy 0.77.0 (or Docker for its scanner fallback), and optionally Kind 0.33.0. See the [local development guide](docs/en/configuration/README.md) for the complete check matrix and the [infrastructure guide](docs/en/terraform/README.md) for connected preflight requirements.

## Start locally

Copy local placeholder settings and start the Compose stack:

```sh
cp .env.example .env
make up
```

The client is at [http://localhost:4200](http://localhost:4200), the API is at [http://localhost:8080](http://localhost:8080), and RabbitMQ management is at [http://localhost:15672](http://localhost:15672). Compose runs the client with its same-origin `/api` Nginx proxy.

To develop the client with Angular's dev server, start the backend and dependencies, then run the client in a second terminal:

```sh
docker compose up -d --build --wait db queue cache server
cd client
yarn install --frozen-lockfile
npm start
```

`npm start` uses the development API base `http://localhost:8080` directly; it does not require the client container or Nginx. The production Angular build targets `https://api-auronix.joaopdias.dev.br`. Kubernetes uses its explicit `kubernetes` build configuration with `/api`.

## Common commands

| Command | Purpose |
| --- | --- |
| `make up` / `make down` | Start or stop Compose while retaining named volumes |
| `make logs` | Follow local service logs |
| `make fraud-model` | Generate, validate, train, evaluate, publish, promote, and verify a synthetic candidate |
| `make validate` | Run the main local Java, PostgreSQL, container, Angular, Kubernetes, and Terraform checks |
| `make validate-kind` | Run the opt-in complete-stack integration checks in a local Kind cluster |
| `make aws-preflight` | Run read-only AWS/EKS plans and Kubernetes dry-run checks after local validation |
| `make clean-local-volumes` | **Destructively delete** local Compose volumes; use only for disposable data |

See [local setup and testing](docs/en/configuration/README.md), [fraud-model lifecycle](docs/en/fraud-model.md), [transfer consistency](docs/en/architecture/README.md), [infrastructure and operations](docs/en/terraform/README.md), and [CI and security](docs/en/ci-cd/README.md) for details. The V1-only Flyway migration is intended for fresh databases; do not reset persistent database data or rewrite applied migration history.
