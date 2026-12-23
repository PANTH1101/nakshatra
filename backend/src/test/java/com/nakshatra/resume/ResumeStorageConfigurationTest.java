package com.nakshatra.resume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nakshatra.resume.storage.LocalResumeStorage;
import com.nakshatra.resume.storage.MinioResumeStorageService;
import com.nakshatra.resume.storage.ResumeStorage;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class ResumeStorageConfigurationTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withInitializer(application -> application.getEnvironment().setActiveProfiles("test"))
            .withUserConfiguration(LocalResumeStorage.class, MinioResumeStorageService.class);

    @Test
    void localIsDefaultAndExplicitProvider(@TempDir Path directory) {
        var configuration = context.withPropertyValues("app.resume.directory=" + directory);
        configuration.run(app -> assertThat(app).hasSingleBean(ResumeStorage.class).hasSingleBean(LocalResumeStorage.class));
        configuration.withPropertyValues("app.resume.storage.provider=local")
                .run(app -> assertThat(app).hasSingleBean(ResumeStorage.class).hasSingleBean(LocalResumeStorage.class));
    }

    @Test
    void missingCredentialsFailBeforeMakingNetworkCalls() {
        context.withPropertyValues("app.resume.storage.provider=minio").run(app -> {
            assertThat(app).hasFailed();
            assertThat(app.getStartupFailure()).hasRootCauseMessage(
                    "Set MINIO_ACCESS_KEY and MINIO_SECRET_KEY for MinIO resume storage");
        });
    }

    @Test
    void unreachableEndpointFailsWithSafeStorageError() throws Exception {
        int port;
        try (var reservation = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = reservation.getLocalPort();
        }
        initializationFails(port);
    }

    @Test
    void stalledEndpointIsBoundedByRequestTimeout() throws Exception {
        try (var stalled = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            long start = System.nanoTime();
            initializationFails(stalled.getLocalPort());
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isBetween(Duration.ofMillis(100), Duration.ofSeconds(4));
        }
    }

    private void initializationFails(int port) throws Exception {
        var settings = new MinioResumeStorageService.Settings(URI.create("http://localhost:" + port),
                "test-access", "test-secret", "nakshatra-resumes", true,
                Duration.ofMillis(200), Duration.ofMillis(300));
        var storage = new MinioResumeStorageService(settings);
        try {
            assertThatThrownBy(storage::initialize).isInstanceOf(IOException.class)
                    .hasMessageContaining("Could not initialize the MinIO resume bucket")
                    .hasMessageNotContaining("test-access").hasMessageNotContaining("test-secret");
        } finally {
            storage.close();
        }
    }
}
