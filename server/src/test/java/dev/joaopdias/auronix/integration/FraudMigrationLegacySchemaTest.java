package dev.joaopdias.auronix.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.DriverManager;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

class FraudMigrationLegacySchemaTest {
    @Test
    void baselinesLegacySchemaAndBackfillsSettledTransferHistory() throws Exception {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine")
            .withDatabaseName("auronix_legacy")
            .withUsername("auronix")
            .withPassword("auronix")) {
            postgres.start();
            UUID payerUserId = UUID.randomUUID();
            UUID payerAccountId = UUID.randomUUID();
            UUID payeeUserId = UUID.randomUUID();
            UUID payeeAccountId = UUID.randomUUID();
            UUID transferId = UUID.randomUUID();

            try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var statement = connection.createStatement()) {
                statement.execute("CREATE TABLE users (id UUID PRIMARY KEY, email VARCHAR(255) NOT NULL UNIQUE, name VARCHAR(150) NOT NULL, password VARCHAR(255) NOT NULL, created_at TIMESTAMPTZ NOT NULL)");
                statement.execute("CREATE TABLE accounts (id UUID PRIMARY KEY, fk_user_id UUID NOT NULL UNIQUE REFERENCES users(id), balance BIGINT NOT NULL CHECK (balance >= 0), version BIGINT NOT NULL)");
                statement.execute("""
                    CREATE TABLE ledger_transactions (
                        id UUID PRIMARY KEY,
                        fk_payer_account_id UUID NOT NULL REFERENCES accounts(id),
                        fk_payee_account_id UUID NOT NULL REFERENCES accounts(id),
                        amount BIGINT NOT NULL,
                        payer_balance_before BIGINT NOT NULL,
                        payer_balance_after BIGINT NOT NULL,
                        payee_balance_before BIGINT NOT NULL,
                        payee_balance_after BIGINT NOT NULL,
                        type VARCHAR(30) NOT NULL,
                        status VARCHAR(30) NOT NULL,
                        created_at TIMESTAMPTZ NOT NULL
                    )
                    """);
                statement.execute("INSERT INTO users (id, email, name, password, created_at) VALUES ('" + payerUserId + "', 'payer@example.test', 'Payer', 'hash', now()), ('" + payeeUserId + "', 'payee@example.test', 'Payee', 'hash', now())");
                statement.execute("INSERT INTO accounts (id, fk_user_id, balance, version) VALUES ('" + payerAccountId + "', '" + payerUserId + "', 1000, 0), ('" + payeeAccountId + "', '" + payeeUserId + "', 0, 0)");
                statement.execute("INSERT INTO ledger_transactions VALUES ('" + transferId + "', '" + payerAccountId + "', '" + payeeAccountId + "', 425, 1425, 1000, 0, 425, 'TRANSFER', 'COMPLETED', TIMESTAMPTZ '2026-12-01 12:30:00+00')");
            }

            Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .baselineOnMigrate(true)
                .baselineVersion("1")
                .load()
                .migrate();

            try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var migrationStatement = connection.createStatement();
                 var history = migrationStatement.executeQuery("SELECT count(*) FROM flyway_schema_history WHERE version = '2' AND type = 'SQL' AND success")) {
                assertThat(history.next()).isTrue();
                assertThat(history.getInt(1)).isEqualTo(1);
                try (var completeSchema = connection.prepareStatement("SELECT to_regclass('public.outbox_events') IS NOT NULL AND to_regclass('public.processed_events') IS NOT NULL")) {
                    try (var result = completeSchema.executeQuery()) {
                        assertThat(result.next()).isTrue();
                        assertThat(result.getBoolean(1)).isTrue();
                    }
                }
            }

            try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var statement = connection.prepareStatement("SELECT payer_user_id, payer_account_id, payee_account_id, amount, status, reason_codes FROM fraud_transfer_requests WHERE id = ?")) {
                statement.setObject(1, transferId);
                try (var result = statement.executeQuery()) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getObject("payer_user_id", UUID.class)).isEqualTo(payerUserId);
                    assertThat(result.getObject("payer_account_id", UUID.class)).isEqualTo(payerAccountId);
                    assertThat(result.getObject("payee_account_id", UUID.class)).isEqualTo(payeeAccountId);
                    assertThat(result.getLong("amount")).isEqualTo(425);
                    assertThat(result.getString("status")).isEqualTo("COMPLETED");
                    assertThat(result.getString("reason_codes")).contains("LEGACY_SETTLED_TRANSFER");
                }
            }
        }
    }
}
