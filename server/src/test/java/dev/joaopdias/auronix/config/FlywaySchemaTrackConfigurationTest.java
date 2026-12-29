package dev.joaopdias.auronix.config;

import static org.assertj.core.api.Assertions.assertThat;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

class FlywaySchemaTrackConfigurationTest {
    @Test
    void selectsCompleteInitialTrackForAnEmptyDatabase() {
        try (PostgreSQLContainer<?> postgres = postgres()) {
            postgres.start();
            FluentConfiguration configuration = configured(postgres);

            customize(postgres, configuration);

            assertThat(locations(configuration)).containsExactlyInAnyOrder(
                "classpath:db/initial",
                "classpath:db/migration/common"
            );
            assertThat(configuration.isBaselineOnMigrate()).isFalse();
        }
    }

    @Test
    void selectsForwardTrackWhenV2IsAlreadyRecorded() {
        try (PostgreSQLContainer<?> postgres = postgres()) {
            postgres.start();
            Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
            FluentConfiguration configuration = configured(postgres);

            customize(postgres, configuration);

            assertThat(locations(configuration)).containsExactly("classpath:db/migration");
            assertThat(configuration.isBaselineOnMigrate()).isTrue();
        }
    }

    @Test
    void selectsForwardTrackForLegacyTablesWithoutFlywayHistory() throws Exception {
        try (PostgreSQLContainer<?> postgres = postgres()) {
            postgres.start();
            try (var connection = java.sql.DriverManager.getConnection(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var statement = connection.createStatement()) {
                statement.execute("CREATE TABLE users (id UUID PRIMARY KEY)");
            }
            FluentConfiguration configuration = configured(postgres);

            customize(postgres, configuration);

            assertThat(locations(configuration)).containsExactly("classpath:db/migration");
            assertThat(configuration.isBaselineOnMigrate()).isTrue();
        }
    }

    private PostgreSQLContainer<?> postgres() {
        return new PostgreSQLContainer<>("postgres:17-alpine")
            .withDatabaseName("auronix_migration_track")
            .withUsername("auronix")
            .withPassword("auronix");
    }

    private FluentConfiguration configured(PostgreSQLContainer<?> postgres) {
        return Flyway.configure()
            .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
            .locations("classpath:db/migration");
    }

    private void customize(PostgreSQLContainer<?> postgres, FluentConfiguration configuration) {
        FlywaySchemaTrackConfiguration migrationConfiguration = new FlywaySchemaTrackConfiguration();
        migrationConfiguration.selectMigrationTrack(dataSource(postgres)).customize(configuration);
    }

    private DataSource dataSource(PostgreSQLContainer<?> postgres) {
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setUrl(postgres.getJdbcUrl());
        dataSource.setUser(postgres.getUsername());
        dataSource.setPassword(postgres.getPassword());
        return dataSource;
    }

    private String[] locations(FluentConfiguration configuration) {
        return java.util.Arrays.stream(configuration.getLocations())
            .map(Object::toString)
            .toArray(String[]::new);
    }
}
