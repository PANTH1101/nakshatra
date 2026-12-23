package com.nakshatra.auth.ratelimit;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

/**
 * In-memory Bucket4j rate limiter with bounded LRU bucket storage.
 * Limits are per application instance, reset on restart, and high-cardinality
 * key churn exceeding {@code maxBuckets} can evict older entries.
 */
@Service
@EnableConfigurationProperties(RateLimitProperties.class)
public class RateLimitService {

    private final RateLimitProperties properties;
    private final Map<String, Bucket> buckets;

    public RateLimitService(RateLimitProperties properties) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        int maxBuckets = Math.max(1, properties.getMaxBuckets());
        this.buckets = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Bucket> eldest) {
                return size() > maxBuckets;
            }
        });
    }

    public record RateLimitDecision(boolean allowed, long retryAfterSeconds) {
    }

    public RateLimitDecision tryConsume(String routeKey, String clientKey) {
        if (!properties.isEnabled()) {
            return new RateLimitDecision(true, 0);
        }
        RateLimitProperties.RuleConfig rule = properties.getRules().get(routeKey);
        if (rule == null || rule.getCapacity() <= 0 || rule.getRefillSeconds() <= 0) {
            return new RateLimitDecision(true, 0);
        }

        String bucketKey = routeKey + ":" + clientKey;
        Bucket bucket = buckets.computeIfAbsent(bucketKey, ignored -> createBucket(rule));
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (probe.isConsumed()) {
            return new RateLimitDecision(true, 0);
        }
        long waitSeconds = Math.max(1L, TimeUnit.NANOSECONDS.toSeconds(probe.getNanosToWaitForRefill()) + 1L);
        return new RateLimitDecision(false, waitSeconds);
    }

    int getBucketCount() {
        return buckets.size();
    }

    private static Bucket createBucket(RateLimitProperties.RuleConfig rule) {
        Bandwidth limit = Bandwidth.builder()
                .capacity(rule.getCapacity())
                .refillGreedy(rule.getCapacity(), Duration.ofSeconds(rule.getRefillSeconds()))
                .build();
        return Bucket.builder().addLimit(limit).build();
    }
}
