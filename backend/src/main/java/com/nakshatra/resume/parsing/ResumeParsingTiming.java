package com.nakshatra.resume.parsing;

import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/** Correlates elapsed stages with the worker claim without recording applicant or document data. */
public final class ResumeParsingTiming {
    private static final Logger log = LoggerFactory.getLogger(ResumeParsingTiming.class);

    public enum Stage {
        CLAIM_DB, ELIGIBILITY_DB, DOWNLOAD_TRANSACTION, STORAGE_READ_AND_VERIFY, TIKA_EXTRACTION,
        LOCAL_CAPACITY_ACQUISITION, PROVIDER_CALL, CANDIDATE_PROCESSING, FAILURE_TRANSACTION, PUBLISH_TRANSACTION
    }

    private ResumeParsingTiming() {}

    public static <T> T measure(Stage stage, Supplier<T> action) {
        long started = System.nanoTime();
        try {
            return action.get();
        } finally {
            record(stage, started);
        }
    }

    public static void record(Stage stage, long started) {
        String job = MDC.get("resumeParseJob");
        if (job != null) {
            log.info("resume_parse_timing jobId={} attempt={} stage={} elapsedMs={}",
                    job, MDC.get("resumeParseAttempt"), stage, elapsedMillis(started));
        }
    }

    public static long elapsedMillis(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }
}
