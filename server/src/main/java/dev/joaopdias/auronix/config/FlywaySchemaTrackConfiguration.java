package dev.joaopdias.auronix.config;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Set;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class FlywaySchemaTrackConfiguration {
    private static final Logger logger = LoggerFactory.getLogger(FlywaySchemaTrackConfiguration.class);
    private static final String[] FRESH_LOCATIONS = {
            "classpath:db/initial",
            "classpath:db/migration/common"
    };
    private static final String[] LEGACY_LOCATIONS = {
            "classpath:db/migration"
    };
    private static final Set<String> APPLICATION_TABLES = Set.of(
            "users", "accounts", "ledger_transactions", "payment_requests", "processed_events",
            "outbox_events", "fraud_model_versions", "fraud_model_promotion_audit", "fraud_transfer_requests");

    @Bean
    FlywayConfigurationCustomizer selectMigrationTrack(DataSource dataSource) {
        return configuration -> {
            MigrationTrack track = detectTrack(dataSource);
            if (track == MigrationTrack.NOT_POSTGRESQL)
                return;

            if (track == MigrationTrack.FRESH) {
                configuration.locations(FRESH_LOCATIONS);
                configuration.baselineOnMigrate(false);
                logger.info("Using the complete initial Flyway schema for an empty PostgreSQL database");
            } else {
                configuration.locations(LEGACY_LOCATIONS);
                configuration.baselineOnMigrate(true);
                logger.info("Using the forward-only Flyway upgrade track for an existing PostgreSQL schema");
            }

            configuration.baselineVersion("1");
        };
    }

    private MigrationTrack detectTrack(DataSource dataSource) {
        try (Connection connection = dataSource.getConnection()) {
            if (!"PostgreSQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName()))
                return MigrationTrack.NOT_POSTGRESQL;

            Set<String> tables = publicTables(connection);
            if (tables.contains("flyway_schema_history")) {
                try (Statement statement = connection.createStatement();
                        ResultSet result = statement.executeQuery("""
                                SELECT version, type, description
                                  FROM public.flyway_schema_history
                                 WHERE success
                                 ORDER BY installed_rank
                                """)) {
                    boolean hasHistory = false;

                    while (result.next()) {
                        hasHistory = true;
                        if ("1".equals(result.getString("version"))
                                && "SQL".equals(result.getString("type"))
                                && "initial schema".equals(result.getString("description"))) {
                            return MigrationTrack.FRESH;
                        }
                    }

                    if (hasHistory)
                        return MigrationTrack.LEGACY;
                }
            }

            return tables.stream().anyMatch(APPLICATION_TABLES::contains)
                    ? MigrationTrack.LEGACY
                    : MigrationTrack.FRESH;
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not select the Flyway migration track without changing the database",
                    exception);
        }
    }

    private Set<String> publicTables(Connection connection) throws SQLException {
        Set<String> tables = new HashSet<>();

        try (Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery("""
                        SELECT table_name
                          FROM information_schema.tables
                         WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
                        """)) {
            while (result.next())
                tables.add(result.getString(1));
        }

        return tables;
    }

    private enum MigrationTrack {
        FRESH,
        LEGACY,
        NOT_POSTGRESQL
    }
}
