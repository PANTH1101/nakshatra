package com.nakshatra.job;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.DriverManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
class JobMigrationIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> postgres =
            new PostgreSQLContainer<>(System.getProperty("nakshatra.jobs.postgres", "postgres:16-alpine"));

    private Flyway at(String target) {
        return Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .schemas("app").defaultSchema("app").target(target).load();
    }

    @Test
    void upgradesExistingV10DatabaseAndPreservesAccounts() throws Exception {
        assertThat(at("10").migrate().migrationsExecuted).isEqualTo(10);
        try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             var sql = connection.createStatement()) {
            sql.executeUpdate("INSERT INTO app.users(email) VALUES ('v10-upgrade@example.invalid')");
            try (var before = sql.executeQuery("SELECT to_regclass('app.jobs') IS NULL")) {
                assertThat(before.next() && before.getBoolean(1)).isTrue();
            }
            var upgrade = at("11");
            assertThat(upgrade.migrate().migrationsExecuted).isEqualTo(1);
            assertThat(upgrade.info().current().getVersion().toString()).isEqualTo("11");
            try (var after = sql.executeQuery("""
                    SELECT email, to_regclass('app.jobs') IS NOT NULL AS jobs_present
                    FROM app.users WHERE email = 'v10-upgrade@example.invalid'
                    """)) {
                assertThat(after.next()).isTrue();
                assertThat(after.getString("email")).isEqualTo("v10-upgrade@example.invalid");
                assertThat(after.getBoolean("jobs_present")).isTrue();
            }
            upgrade.validate();
        }
    }
}
