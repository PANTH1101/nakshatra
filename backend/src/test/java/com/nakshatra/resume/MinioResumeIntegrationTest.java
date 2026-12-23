package com.nakshatra.resume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.HttpMethod.DELETE;

import com.nakshatra.auth.entity.Role;
import com.nakshatra.resume.storage.LocalResumeStorage;
import com.nakshatra.resume.storage.MinioResumeStorageService;
import com.nakshatra.resume.storage.ResumeStorage;
import io.minio.ListObjectsArgs;
import io.minio.MinioClient;
import io.minio.StatObjectArgs;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.junit.jupiter.Container;

class MinioResumeIntegrationTest extends ResumeStorageContract {
    private static final String ACCESS = UUID.randomUUID().toString();
    private static final String SECRET = UUID.randomUUID().toString();
    private static final String BUCKET = "nakshatra-resumes";

    @Container
    static final GenericContainer<?> minio = new GenericContainer<>(new ImageFromDockerfile()
            .withFileFromPath("Dockerfile", minioDockerfile()))
            .withEnv("MINIO_ROOT_USER", ACCESS).withEnv("MINIO_ROOT_PASSWORD", SECRET)
            .withExposedPorts(9000).withCommand("server", "/data")
            .waitingFor(Wait.forHttp("/minio/health/ready"));

    @Autowired ApplicationContext context;

    private static Path minioDockerfile() {
        Path sharedDockerfile = Path.of("docker", "minio", "Dockerfile");
        // Maven runs in backend/. IDE test runners can use the repository root.
        return Files.isRegularFile(sharedDockerfile) ? sharedDockerfile : Path.of("..").resolve(sharedDockerfile);
    }

    private static String endpoint() {
        return "http://" + minio.getHost() + ":" + minio.getMappedPort(9000);
    }

    @DynamicPropertySource
    static void minioProperties(DynamicPropertyRegistry properties) {
        properties.add("app.resume.storage.provider", () -> "minio");
        properties.add("app.resume.storage.minio.endpoint", MinioResumeIntegrationTest::endpoint);
        properties.add("app.resume.storage.minio.access-key", () -> ACCESS);
        properties.add("app.resume.storage.minio.secret-key", () -> SECRET);
    }

    @Override
    long countFiles() throws Exception {
        long count = 0;
        try (var client = sdk()) {
            for (var item : client.listObjects(ListObjectsArgs.builder().bucket(BUCKET).build())) {
                item.get();
                count++;
            }
        }
        return count;
    }

    private MinioClient sdk() {
        return MinioClient.builder().endpoint(endpoint()).credentials(ACCESS, SECRET).build();
    }

    @Test
    void initializesBucketIdempotentlyAndKeepsAnonymousDownloadsDenied() throws Exception {
        assertThat(context.getBeansOfType(ResumeStorage.class)).hasSize(1);
        assertThat(context.getBeansOfType(LocalResumeStorage.class)).isEmpty();
        var adapter = context.getBean(MinioResumeStorageService.class);
        adapter.initialize();
        adapter.initialize();

        String owner = login(Role.APPLICANT);
        byte[] pdf = ResumeDocuments.pdf();
        var detail = post(owner, "", "Private résumé.pdf", "application/pdf", pdf, 201);
        var id = detail.at("/resume/id").asText();
        var key = jdbc.queryForObject("SELECT object_key::text FROM app.resume_versions WHERE resume_id = ?::uuid",
                String.class, id);
        try (var client = sdk()) {
            var stat = client.statObject(StatObjectArgs.builder().bucket(BUCKET).object(key).build());
            assertThat(stat.contentType()).isEqualTo("application/pdf");
            assertThat(stat.size()).isEqualTo(pdf.length);
        }
        assertThat(adapter.exists(key)).isTrue();
        assertThat(HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(endpoint() + "/" + BUCKET + "/" + key))
                .GET().build(), HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
        json(owner, DELETE, "/" + id, 200);
        assertThat(adapter.exists(key)).isFalse();
        assertThatThrownBy(() -> adapter.open(key)).isInstanceOf(IOException.class);
        adapter.delete(key);
    }

    @Test
    void wrongCredentialsFailBucketInitialization() throws Exception {
        var settings = new MinioResumeStorageService.Settings(URI.create(endpoint()), "wrong-account", SECRET,
                BUCKET, true, Duration.ofSeconds(1), Duration.ofSeconds(3));
        var adapter = new MinioResumeStorageService(settings);
        try {
            assertThatThrownBy(adapter::initialize).isInstanceOf(IOException.class)
                    .hasMessageContaining("MinIO").hasMessageNotContaining(SECRET);
        } finally {
            adapter.close();
        }
    }
}
