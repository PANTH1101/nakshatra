package com.nakshatra.application.retention;

import com.nakshatra.resume.storage.ResumeStorageEnabled;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ResumeStorageEnabled
@ConditionalOnProperty(name = "app.application.cleanup.enabled", havingValue = "true", matchIfMissing = true)
public class RetentionSchedule {
    private static final Logger log = LoggerFactory.getLogger(RetentionSchedule.class);
    private final ApplicationRetention cleanup;

    public RetentionSchedule(ApplicationRetention cleanup) {
        this.cleanup = cleanup;
    }

    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler applicationCleanupScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("application-cleanup-");
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }

    @Scheduled(scheduler = "applicationCleanupScheduler", fixedDelayString = "PT1M", initialDelayString = "PT1M")
    public void expire() {
        try {
            cleanup.processBatch();
        } catch (RuntimeException failure) {
            log.error("Application retention batch failed. Check database and private storage health");
        }
    }

    @Scheduled(scheduler = "applicationCleanupScheduler", fixedDelayString = "PT5M", initialDelayString = "PT5M")
    public void reconcile() {
        try {
            cleanup.reconcile();
        } catch (IOException | RuntimeException failure) {
            log.warn("Private application inventory reconciliation deferred");
        }
    }
}
