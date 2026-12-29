# Servidor Auronix

Este módulo contém a API Java 25 / Spring Boot, persistência, consumers RabbitMQ e publisher da outbox, distribuição de notificações via Redis e testes de integração PostgreSQL.

Execute `./mvnw test` neste diretório. Na raiz, `bash server/scripts/validate-testcontainers.sh` exige que os testes PostgreSQL executem sem skips. Para iniciar o ambiente local completo, execute `make up` na raiz. Consulte [arquitetura e consistência das transferências](../docs/pt-br/arquitetura/README.md), [endpoints da aplicação](../docs/pt-br/aplicacao/README.md) e o [índice de documentação em português](../docs/pt-br/README.md).
