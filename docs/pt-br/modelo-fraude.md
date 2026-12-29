# Ciclo de vida do modelo antifraude

`models/` é um módulo Python offline e de execução limitada. Ele gera tentativas sintéticas, valida JSONL, treina regressão logística, avalia um candidato temporal e publica seus parâmetros no PostgreSQL. Python não oferece uma API de score online: o Spring Boot lê o modelo ativo e calcula o score durante o processamento da transferência.

## Preparar, validar e treinar

Python 3.11 a 3.13 é suportado; `uv.lock` fixa as dependências:

```sh
cd models
uv sync --locked --extra test
uv run auronix-fraud generate --seed 574749 --accounts 100 --events 20000 --duration-days 30 --fraud-rate 0.02 --output data/auronix_synthetic.jsonl
uv run auronix-fraud validate data/auronix_synthetic.jsonl
uv run auronix-fraud train data/auronix_synthetic.jsonl --output data/fraud_model_candidate.json --max-review-rate 0.20
uv run auronix-fraud evaluate data/auronix_synthetic.jsonl data/fraud_model_candidate.json
```

A geração também cria `data/auronix_synthetic.accounts.json` com IDs de conta e usuário, criação das contas e saldos iniciais para replay. O objeto `event` de cada envelope continua compatível com `CreateTransferEvent` (`eventId`, `payerUserId`, `payeeAccountId`, `amount`). Timestamp, mapeamento de contas, features, label e cenário ficam fora do payload. Dados e artefatos gerados são ignorados pelo Git.

O simulador usa seed, garante as duas classes e controla a proporção fraudulenta final, inclusive nos bursts de velocidade. O tempo cobre a duração configurada. A idade das contas avança com o relógio simulado. Contagens históricas incluem toda tentativa anterior, mesmo quando depois recusada ou encaminhada para análise; isso corresponde ao histórico persistido e ao cálculo Java.

`validate` verifica cada linha, grava um relatório JSON irmão e sai com erro se houver rejeições; cada linha inválida recebe número e motivos. Valor alto, por si só, é uma transação válida e permanece como possível sinal. O treinamento falha se houver linha rejeitada, divisão temporal sem exemplos suficientes de ambas as classes ou feature proibida. `scenario` serve somente para relatórios e nunca entra no modelo.

## Features, avaliação e artefato

O contrato ordenado de features está em [`contracts.py`](../../models/src/auronix_fraud/contracts.py), schema versão 1. Normalização é ajustada apenas nos 70% mais antigos para treino; os 15% seguintes escolhem o limiar de análise respeitando `--max-review-rate`; os 15% mais recentes ficam reservados para a avaliação final. Os relatórios incluem taxa de fraude por divisão, average precision, precisão, recall, matriz de confusão, fração encaminhada para análise, métricas por cenário e baseline simples.

O limiar apenas encaminha para análise humana; ele não bloqueia automaticamente. O candidato é JSON, não pickle, e inclui algoritmo, versão de schema, ordem de features, médias e escalas, coeficientes e intercepto, limiar, métricas, hash SHA-256 do dataset, seed, versão do gerador, janela temporal, contagens e commit de origem. A versão deriva do hash do dataset e da configuração, então uma execução idêntica reproduz a versão; dados/configuração diferentes geram outra.

## Publicar e promover

Execute PostgreSQL com o schema Flyway já aplicado. A CLI usa uma role publicadora separada por `AURONIX_MODEL_DATABASE_URL` ou pelas variáveis `AURONIX_MODEL_DB_HOST`, `AURONIX_MODEL_DB_PORT`, `AURONIX_MODEL_DB_NAME`, `AURONIX_MODEL_DB_USER` e `AURONIX_MODEL_DB_PASSWORD`:

```sh
uv run auronix-fraud publish data/fraud_model_candidate.json
uv run auronix-fraud promote <model-version> --actor operator --reason "candidate reviewed"
```

Publicar grava um candidato inativo e verifica checksum. Promover chama uma função PostgreSQL auditada que bloqueia o registry, desativa a versão anterior, ativa o candidato e grava auditoria em uma única transação. Java lê o modelo ativo e persiste decisões com sua role de aplicação. A role Python publica/promove; a role Java lê o registry e grava decisões. Nenhuma precisa das credenciais da outra.

Java valida checksum, algoritmo, schema e ordem permitida antes de carregar o modelo em memória. As features usam horário recebido no servidor, idade da conta, montante em unidade monetária menor, contagens de tentativas anteriores em uma hora/24 horas/30 dias, minutos desde a tentativa anterior, primeira transferência ao beneficiário em 30 dias e tentativas anteriores para aquele beneficiário. Contagens incluem todos os estados; sem histórico de 30 dias, a mediana de referência é 5.000 unidades menores. O teste de paridade Python/Java usa vetor fixo e tolerância absoluta `1e-12`.

As solicitações persistem estado `PENDING_EVALUATION`, `UNDER_REVIEW`, `REJECTED`, `COMPLETED` ou `TECHNICAL_FAILURE`. Análise não liquida fundos; score acima do limiar não é recusa automática. Falta de modelo ou falha técnica não aprova a transferência. A API de estado mostra apenas dados destinados ao cliente, sem score, limiar, versão ativa ou códigos internos.

## Limitações

Labels e cenários sintéticos codificam as premissas do próprio simulador. Métricas demonstram uma pipeline reproduzível e compatibilidade de parâmetros Java/Python, mas não provam desempenho contra fraude real nem autorizam bloqueio automático. Execute testes com `uv run pytest`. No ambiente de produção, dê acesso ao PostgreSQL somente por runner privado na VPC ou caminho aprovado de VPN/SSM; não exponha o banco publicamente.

## Migrações e autorização step-up

Flyway é o único responsável por criar ou alterar o schema; Hibernate roda em modo `validate`. Bancos novos executam `V1__initial_schema.sql`, seguido por `V2__webauthn_step_up.sql`, que adiciona credenciais, challenges duráveis de uso único, auditoria de autorização, índice por pagador/estado/data e o estado explícito de autorização para liquidação. Um banco com histórico Flyway diferente ou preexistente exige uma estratégia de compatibilidade deliberada. Não reescreva nem remova migrações aplicadas em banco persistente ou implantado. O reset explícito do README raiz serve somente para dados locais descartáveis.
