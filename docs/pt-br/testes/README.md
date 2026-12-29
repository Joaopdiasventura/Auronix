# Testes

Execute testes Java com `cd server && ./mvnw test`. A integração PostgreSQL Testcontainers pode ser exigida com `bash server/scripts/validate-testcontainers.sh`; o script falha se o relatório estiver ausente, vazio, ignorado ou contiver falhas/erros. Os workflows também executam os testes Python e Angular.

Validação offline:

```sh
bash server/scripts/validate-k8s-offline.sh
bash server/scripts/validate-terraform.sh
```

A validação Kubernetes renderiza os overlays `local`, `staging` e `production`, verifica client/server/PostgreSQL/RabbitMQ/Redis e ausência de workload de treinamento, e usa kubeconform. Terraform executa format, init sem backend, validate, testes com providers mockados e scan Trivy.

Integração Kind:

```sh
bash server/scripts/validate-k8s-kind.sh
```

O script constrói e carrega imagens apenas localmente, valida proxy client-server, saúde e dependências, PVC e persistência PostgreSQL após substituir Pod, probes, rollout/rollback e ausência de workload fraud-model. Ele usa apenas contexto Kind local verificado por endpoint loopback. O preflight AWS é executado separadamente depois das validações locais e é somente leitura.
