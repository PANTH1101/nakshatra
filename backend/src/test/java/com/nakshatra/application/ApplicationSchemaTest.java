package com.nakshatra.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nakshatra.application.entity.ApplicationStatus;
import com.nakshatra.application.service.ApplicationPolicy;
import com.nakshatra.common.exception.ConflictException;
import com.nakshatra.application.retention.ApplicationRetention;
import com.nakshatra.application.retention.RetentionSchedule;
import java.util.UUID;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

class ApplicationSchemaTest {
    @Test
    void registersBothTasksAndStopsTheDedicatedSchedulerWithItsContext() {
        var context = new AnnotationConfigApplicationContext();
        context.getEnvironment().setActiveProfiles("test");
        context.getEnvironment().getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource(
                "scheduler-contract", java.util.Map.of("app.application.cleanup.enabled","true")));
        context.registerBean(ApplicationRetention.class, () -> org.mockito.Mockito.mock(ApplicationRetention.class));
        context.register(RetentionSchedule.class);
        java.util.concurrent.ScheduledThreadPoolExecutor pool;
        try (context) {
            context.refresh();
            pool = context.getBean("applicationCleanupScheduler", ThreadPoolTaskScheduler.class)
                    .getScheduledThreadPoolExecutor();
            assertThat(pool.getCorePoolSize()).isOne();
            assertThat(context.getBean(ScheduledAnnotationBeanPostProcessor.class).getScheduledTasks()).hasSize(2);
        }
        assertThat(pool.isShutdown()).isTrue();
        assertThat(pool.getQueue()).isEmpty();
    }

    @Test
    void upgradesPopulatedV11AndValidatesTheFullMigrationChain() throws Exception {
        try (var pg = new PostgreSQLContainer<>("postgres:16-alpine")) {
            pg.start();
            var config = Flyway.configure().dataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword())
                    .defaultSchema("public").schemas("public","app");
            config.target("11").load().migrate();
            try (var sql = pg.createConnection("").createStatement()) {
                var draft = UUID.randomUUID();
                sql.execute("INSERT INTO app.users(email,status) VALUES ('fictional@example.invalid','ACTIVE')");
                sql.execute("INSERT INTO app.jobs(id,title,recruiter_id) SELECT '" + draft + "','Prototype',id FROM app.users");
                var upgrade = config.target("12").load();
                assertThat(upgrade.migrate().migrationsExecuted).isOne();
                upgrade.validate();
                assertThat(upgrade.migrate().migrationsExecuted).isZero();
                var binding = config.target("13").load();
                assertThat(binding.migrate().migrationsExecuted).isOne();
                binding.validate();
                assertThat(binding.migrate().migrationsExecuted).isZero();
                try (var row = sql.executeQuery("SELECT id,title FROM app.jobs")) {
                    assertThat(row.next()).isTrue();
                    assertThat(row.getObject(1, UUID.class)).isEqualTo(draft);
                    assertThat(row.getString(2)).isEqualTo("Prototype");
                }
            }
        }
    }

    @Test
    void validatesCapturedRetentionDurations() {
        assertThat(new ApplicationPolicy(90,365).eventDays()).isEqualTo(90);
        assertThatThrownBy(() -> new ApplicationPolicy(0,365)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ApplicationPolicy(91,90)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ApplicationPolicy(1,366)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void exhaustivelyChecksEachRoleAndEachPairOfStates() {
        var allowed = java.util.Set.of("SUBMITTED:UNDER_REVIEW","SUBMITTED:REJECTED",
                "UNDER_REVIEW:SHORTLISTED","UNDER_REVIEW:REJECTED","SHORTLISTED:REJECTED");
        for (var from : ApplicationStatus.values()) {
            for (var to : ApplicationStatus.values()) {
                if (allowed.contains(from + ":" + to)) from.requireTransition(to,true);
                else assertThatThrownBy(() -> from.requireTransition(to,true)).isInstanceOf(ConflictException.class);
                if (to == ApplicationStatus.WITHDRAWN && !from.terminal()) from.requireTransition(to,false);
                else assertThatThrownBy(() -> from.requireTransition(to,false)).isInstanceOf(ConflictException.class);
            }
        }
    }
}
