package com.nakshatra.resume.storage;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.annotation.ElementType;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.env.Profiles;
import org.springframework.core.type.AnnotatedTypeMetadata;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Conditional(ResumeStorageEnabled.ProviderAvailable.class)
public @interface ResumeStorageEnabled {
    class ProviderAvailable implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            var environment = context.getEnvironment();
            String provider = environment.getProperty("app.resume.storage.provider", "local");
            return switch (provider) {
                case "minio" -> true;
                case "local" -> environment.acceptsProfiles(Profiles.of("(dev | test) & !prod"));
                default -> throw new IllegalArgumentException("Set app.resume.storage.provider to local or minio");
            };
        }
    }
}
