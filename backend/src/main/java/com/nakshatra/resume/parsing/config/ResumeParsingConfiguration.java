package com.nakshatra.resume.parsing.config;

import com.nakshatra.resume.parsing.dto.ResumeCandidateDraft;
import com.nakshatra.resume.parsing.dto.ResumeParseFailure;
import com.nakshatra.resume.parsing.service.ResumeCandidateGenerator;
import com.nakshatra.resume.parsing.service.ResumeGenerationException;
import com.nakshatra.resume.storage.ResumeStorageEnabled;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
@ResumeStorageEnabled
@EnableConfigurationProperties(ResumeParsingSettings.class)
public class ResumeParsingConfiguration {

    @Bean
    @Profile("test")
    @ConditionalOnProperty(name = "app.resume.parsing.provider", havingValue = "fixture")
    ResumeCandidateGenerator resumeCandidateGenerator() {
        return extraction -> ResumeCandidateDraft.empty();
    }

    @Bean
    @ConditionalOnProperty(name = "app.resume.parsing.provider", havingValue = "disabled", matchIfMissing = true)
    ResumeCandidateGenerator disabledResumeCandidateGenerator() {
        return extraction -> { throw new ResumeGenerationException(ResumeParseFailure.AI_DISABLED); };
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ResumeStorageEnabled
    @ConditionalOnProperty(name = "app.resume.parsing.worker-enabled", havingValue = "true", matchIfMissing = true)
    static class Scheduling {

        @Bean(defaultCandidate = false)
        ThreadPoolTaskScheduler resumeParsingScheduler() {
            var scheduler = new ThreadPoolTaskScheduler();
            scheduler.setPoolSize(1);
            scheduler.setThreadNamePrefix("resume-parsing-");
            return scheduler;
        }
    }
}
