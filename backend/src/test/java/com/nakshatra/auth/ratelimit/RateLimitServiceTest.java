package com.nakshatra.auth.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.mock.web.MockHttpServletRequest;

class RateLimitServiceTest {

    @Test
    void enforcesCapacityAndIsolatesClientsAndCapsBucketStorage() {
        var props = new RateLimitProperties();
        props.setEnabled(true);
        props.setMaxBuckets(3);
        props.setRules(Map.of("login", new RateLimitProperties.RuleConfig(2, 60)));

        var service = new RateLimitService(props);

        assertThat(service.tryConsume("login", "ip:1.1.1.1").allowed()).isTrue();
        assertThat(service.tryConsume("login", "ip:1.1.1.1").allowed()).isTrue();
        var rejected = service.tryConsume("login", "ip:1.1.1.1");
        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.retryAfterSeconds()).isGreaterThanOrEqualTo(1L);

        // Independent keys fill capacity (3) and evict oldest accessed ("ip:1.1.1.1")
        assertThat(service.tryConsume("login", "ip:2.2.2.2").allowed()).isTrue();
        assertThat(service.tryConsume("login", "ip:3.3.3.3").allowed()).isTrue();
        assertThat(service.tryConsume("login", "ip:4.4.4.4").allowed()).isTrue();

        // Bounded LRU cache never exceeds maxBuckets (3)
        assertThat(service.getBucketCount()).isEqualTo(3);

        // Evicted bucket is recreated on next access
        assertThat(service.tryConsume("login", "ip:1.1.1.1").allowed()).isTrue();
    }

    @Test
    void clientIpResolverHonorsForwardedHeadersOnlyForConfiguredTrustedProxies() {
        var props = new RateLimitProperties();
        props.setTrustForwardHeaders(false);
        props.setTrustedProxies(List.of("10.0.0.0/8", "127.0.0.1"));
        var resolver = new ClientIpResolver(props);

        var fromTrustedProxy = new MockHttpServletRequest();
        fromTrustedProxy.setRemoteAddr("10.0.0.5");
        fromTrustedProxy.addHeader("X-Forwarded-For", "203.0.113.99, 10.0.0.5");

        // Disabled globally -> ignores X-Forwarded-For
        assertThat(resolver.resolve(fromTrustedProxy)).isEqualTo("10.0.0.5");

        // Enabled + trusted proxy -> uses validated forwarded IP
        props.setTrustForwardHeaders(true);
        assertThat(resolver.resolve(fromTrustedProxy)).isEqualTo("203.0.113.99");

        // Enabled + untrusted client -> ignores spoofed X-Forwarded-For
        var fromUntrustedClient = new MockHttpServletRequest();
        fromUntrustedClient.setRemoteAddr("198.51.100.10");
        fromUntrustedClient.addHeader("X-Forwarded-For", "203.0.113.99");
        assertThat(resolver.resolve(fromUntrustedClient)).isEqualTo("198.51.100.10");

        // Enabled + trusted proxy + malformed forwarded IP -> falls back to remoteAddr
        var malformedForwarded = new MockHttpServletRequest();
        malformedForwarded.setRemoteAddr("10.0.0.5");
        malformedForwarded.addHeader("X-Forwarded-For", "evil.example.com:1234");
        assertThat(malformedForwarded.getRemoteAddr()).isEqualTo("10.0.0.5");
        assertThat(resolver.resolve(malformedForwarded)).isEqualTo("10.0.0.5");
    }

    @Test
    void greedyRefillComputesRetryAfterForDifferentCapacities() {
        var props = new RateLimitProperties();
        props.setEnabled(true);
        props.setRules(Map.of(
                "high-volume", new RateLimitProperties.RuleConfig(300, 3600),
                "low-volume", new RateLimitProperties.RuleConfig(20, 3600)));

        var service = new RateLimitService(props);

        for (int i = 0; i < 300; i++) {
            assertThat(service.tryConsume("high-volume", "ip:127.0.0.1").allowed()).isTrue();
        }
        var devRejected = service.tryConsume("high-volume", "ip:127.0.0.1");
        assertThat(devRejected.allowed()).isFalse();
        // Greedy refill replenishes 300 tokens / 3600s = 1 token every 12s (not full 3600s)
        assertThat(devRejected.retryAfterSeconds()).isBetween(1L, 15L);

        for (int i = 0; i < 20; i++) {
            assertThat(service.tryConsume("low-volume", "ip:198.51.100.1").allowed()).isTrue();
        }
        var prodRejected = service.tryConsume("low-volume", "ip:198.51.100.1");
        assertThat(prodRejected.allowed()).isFalse();
        // Greedy refill replenishes 20 tokens / 3600s = 1 token every 180s
        assertThat(prodRejected.retryAfterSeconds()).isBetween(170L, 185L);
    }

    @Test
    void activeRulesRemainConfigurableWithoutRefreshInBothProfiles() {
        RateLimitProperties devProps = bindRateLimitProperties("dev", Map.of());
        assertThat(devProps.isEnabled()).isTrue();
        assertThat(devProps.isTrustForwardHeaders()).isFalse();
        assertThat(devProps.getRules()).doesNotContainKey("refresh");
        assertThat(devProps.getRules().get("login").getCapacity()).isEqualTo(20L);
        assertThat(devProps.getRules().get("login").getRefillSeconds()).isEqualTo(900L);
        assertThat(devProps.getRules().get("register").getCapacity()).isEqualTo(10L);
        assertThat(devProps.getRules().get("forgot-password").getCapacity()).isEqualTo(3L);
        assertThat(devProps.getRules().get("reset-password").getCapacity()).isEqualTo(5L);
        assertThat(devProps.getRules().get("resend-verification").getCapacity()).isEqualTo(3L);
        assertThat(devProps.getRules().get("oauth-start").getCapacity()).isEqualTo(20L);
        assertThat(devProps.getRules().get("oauth-callback").getCapacity()).isEqualTo(20L);
        assertThat(devProps.getRules().get("oauth-link").getCapacity()).isEqualTo(10L);

        RateLimitProperties prodProps = bindRateLimitProperties("prod", Map.of());
        assertThat(prodProps.isEnabled()).isTrue();
        assertThat(prodProps.isTrustForwardHeaders()).isFalse();
        assertThat(prodProps.getRules()).doesNotContainKey("refresh");
        assertThat(prodProps.getRules().get("login").getCapacity()).isEqualTo(20L);
        assertThat(prodProps.getRules().get("login").getRefillSeconds()).isEqualTo(900L);

        RateLimitProperties prodOverride = bindRateLimitProperties(
                "prod",
                Map.of(
                        "RATE_LIMIT_LOGIN_CAPACITY", "45",
                        "RATE_LIMIT_LOGIN_REFILL_SECONDS", "1800"));
        assertThat(prodOverride.getRules().get("login").getCapacity()).isEqualTo(45L);
        assertThat(prodOverride.getRules().get("login").getRefillSeconds()).isEqualTo(1800L);
    }

    private static RateLimitProperties bindRateLimitProperties(String profile, Map<String, Object> envOverrides) {
        ConfigurableEnvironment environment = new StandardEnvironment();
        environment.setActiveProfiles(profile);
        if (!envOverrides.isEmpty()) {
            environment.getPropertySources().addFirst(new MapPropertySource("testOverrides", envOverrides));
        }
        ConfigDataEnvironmentPostProcessor.applyTo(environment, new DefaultResourceLoader(), null);
        return Binder.get(environment).bind("app.rate-limit", RateLimitProperties.class).get();
    }
}
