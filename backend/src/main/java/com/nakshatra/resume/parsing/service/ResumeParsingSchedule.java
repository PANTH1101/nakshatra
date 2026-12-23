package com.nakshatra.resume.parsing.service;

import com.nakshatra.resume.storage.ResumeStorageEnabled;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ResumeStorageEnabled
@ConditionalOnProperty(name = "app.resume.parsing.worker-enabled", havingValue = "true", matchIfMissing = true)
class ResumeParsingSchedule {
    private static final Logger log = LoggerFactory.getLogger(ResumeParsingSchedule.class);
    private final ResumeParsingWorker worker;

    ResumeParsingSchedule(ResumeParsingWorker worker) {
        this.worker = worker;
    }

    @Scheduled(fixedDelayString = "${app.resume.parsing.poll-interval:2s}", scheduler = "resumeParsingScheduler")
    void poll() {
        try {
            worker.runOnce();
        } catch (RuntimeException failure) {
            log.warn("Resume parsing poll failed. Unfinished jobs remain subject to lease recovery");
        }
    }
}
