package com.nakshatra.resume.storage;

import io.minio.BucketExistsArgs;
import io.minio.GetBucketPolicyArgs;
import io.minio.GetBucketVersioningArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.errors.ErrorResponseException;
import io.minio.errors.MinioException;
import io.minio.messages.VersioningConfiguration;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.OkHttpClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.resume.storage.provider", havingValue = "minio")
@EnableConfigurationProperties(MinioResumeStorageService.Settings.class)
public class MinioResumeStorageService implements ResumeStorage {
    @ConfigurationProperties("app.resume.storage.minio")
    public record Settings(URI endpoint, String accessKey, String secretKey, String bucket,
            boolean initializeBucket, Duration connectTimeout, Duration requestTimeout) {
        // Avoid rendering credentials in diagnostics.
        @Override
        public String toString() {
            return "MinIO resume storage settings";
        }
    }

    // Permit only one transport PUT for an application object, including SDK-level retries.
    private final ConcurrentHashMap<String, AtomicBoolean> writers = new ConcurrentHashMap<>();
    private final MinioClient client;
    private final Settings settings;
    private final MinioApplicationSource applicationSource;

    public MinioResumeStorageService(Settings settings) {
        this.settings = settings;
        if (settings.accessKey() == null || settings.accessKey().isBlank()
                || settings.secretKey() == null || settings.secretKey().isBlank()) {
            throw new IllegalArgumentException("Set MINIO_ACCESS_KEY and MINIO_SECRET_KEY for MinIO resume storage");
        }
        URI endpoint = settings.endpoint();
        if (endpoint == null || !("http".equalsIgnoreCase(endpoint.getScheme()) || "https".equalsIgnoreCase(endpoint.getScheme()))
                || endpoint.getHost() == null || endpoint.getUserInfo() != null || endpoint.getQuery() != null
                || endpoint.getFragment() != null || !endpoint.getPath().matches("/?")) {
            throw new IllegalArgumentException("Set MINIO_ENDPOINT to an HTTP(S) origin without credentials");
        }
        if (settings.bucket() == null || !settings.bucket().matches("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]")) {
            throw new IllegalArgumentException("Set MINIO_BUCKET to a valid bucket name");
        }
        checkTimeout(settings.connectTimeout());
        checkTimeout(settings.requestTimeout());
        var http = new OkHttpClient.Builder().connectTimeout(settings.connectTimeout())
                .callTimeout(settings.requestTimeout()).readTimeout(settings.requestTimeout())
                .writeTimeout(settings.requestTimeout()).retryOnConnectionFailure(false)
                .addNetworkInterceptor(chain -> {
                    var request = chain.request();
                    var segments = request.url().pathSegments();
                    int count = segments.size();
                    if ("PUT".equals(request.method()) && count >= 2
                            && "applications".equals(segments.get(count - 2))) {
                        var permit = writers.get(segments.getLast());
                        if (permit == null || !permit.compareAndSet(false, true) || request.url().query() != null) {
                            throw new IOException("Unadmitted private PUT");
                        }
                    }
                    return chain.proceed(request);
                })
                .followRedirects(false).followSslRedirects(false).build();
        client = MinioClient.builder().endpoint(endpoint.toString())
                .credentials(settings.accessKey(), settings.secretKey()).httpClient(http, true).build();
        applicationSource = new MinioApplicationSource(settings, http);
    }

    private void checkTimeout(Duration timeout) {
        if (timeout == null || timeout.compareTo(Duration.ofMillis(1)) < 0
                || timeout.compareTo(Duration.ofMinutes(5)) > 0) {
            throw new IllegalArgumentException("MinIO timeouts must be between 1 ms and 5 minutes");
        }
    }

    @PostConstruct
    public void initialize() throws IOException {
        String bucket = settings.bucket();
        try {
            if (!client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build())) {
                if (!settings.initializeBucket()) throw new IOException("The MinIO resume bucket must be provisioned first");
                try {
                    client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
                } catch (ErrorResponseException e) {
                    if (!hasCode(e, "BucketAlreadyOwnedByYou")) throw e;
                }
            }
            try {
                String policy = client.getBucketPolicy(GetBucketPolicyArgs.builder().bucket(bucket).build());
                if (policy != null && !policy.isBlank()) {
                    throw new IOException("Use a private MinIO resume bucket without a bucket policy");
                }
            } catch (ErrorResponseException e) {
                if (!hasCode(e, "NoSuchBucketPolicy")) throw e;
            }
            var versioning = client.getBucketVersioning(GetBucketVersioningArgs.builder().bucket(bucket).build()).status();
            if (versioning != null && versioning != VersioningConfiguration.Status.OFF) {
                throw new IOException("Use a MinIO resume bucket without bucket versioning");
            }
        } catch (MinioException | IllegalStateException failure) {
            var cause = failure instanceof ErrorResponseException error ? error : null;
            if (cause != null && (hasCode(cause, "AccessDenied") || hasCode(cause, "InvalidAccessKeyId")
                    || hasCode(cause, "SignatureDoesNotMatch"))) {
                throw new IOException("MinIO resume bucket access denied. Check the configured credentials and permissions");
            }
            throw new IOException("Could not initialize the MinIO resume bucket. Check service health and configuration");
        }
    }

    // A normal return for our unique, single PUT is positive acknowledgement. Failure is ambiguous.
    @Override
    public boolean acknowledgesSingleWrite() { return true; }

    @Override
    public void store(String key, byte[] content, String contentType) throws IOException {
        String object = validKey(key);
        String writer = object.startsWith(APPLICATION_PREFIX) ? object.substring(APPLICATION_PREFIX.length()) : null;
        var sent = new AtomicBoolean();
        if (writer != null && writers.putIfAbsent(writer, sent) != null) {
            throw new IOException("Private writer already active");
        }
        try {
            // A single known-length part avoids multipart sessions that could outlive the reservation.
            long partSize = writer == null ? -1L : Math.max(5L * 1024 * 1024, content.length);
            var upload = PutObjectArgs.builder().bucket(settings.bucket()).object(object)
                    .stream(new ByteArrayInputStream(content), (long) content.length, partSize).contentType(contentType);
            upload.extraHeaders(Map.of("If-None-Match", "*"));
            var response = client.putObject(upload.build());
            if (writer != null && (!sent.get() || response.etag() == null || response.etag().isBlank())) {
                throw new IOException("Private write acknowledgement missing");
            }
        } catch (MinioException | IllegalStateException failure) {
            throw new IOException("Could not store the resume object", failure);
        } finally {
            if (writer != null) writers.remove(writer, sent);
        }
    }

    @Override
    public InputStream open(String key) throws IOException {
        try {
            return client.getObject(GetObjectArgs.builder().bucket(settings.bucket()).object(validKey(key)).build());
        } catch (ErrorResponseException e) {
            if (hasCode(e, "NoSuchKey")) throw new FileNotFoundException("Resume object is missing");
            throw new IOException("Could not read the resume object", e);
        } catch (MinioException | IllegalStateException e) {
            throw new IOException("Could not read the resume object", e);
        }
    }

    @Override
    public InputStream openApplicationSource(String key, boolean fresh, Duration remaining) throws IOException {
        ResumeStorage.validated(key);
        if (key.startsWith(APPLICATION_PREFIX)) throw new IOException("Invalid library source");
        return applicationSource.open(key, fresh, remaining);
    }

    @Override
    public void delete(String key) throws IOException {
        try {
            client.removeObject(RemoveObjectArgs.builder().bucket(settings.bucket()).object(validKey(key)).build());
        } catch (ErrorResponseException e) {
            if (!hasCode(e, "NoSuchKey")) throw new IOException("Could not delete the resume object", e);
        } catch (MinioException | IllegalStateException e) {
            throw new IOException("Could not delete the resume object", e);
        }
    }

    @Override
    public boolean exists(String key) throws IOException {
        try {
            client.statObject(StatObjectArgs.builder().bucket(settings.bucket()).object(validKey(key)).build());
            return true;
        } catch (ErrorResponseException e) {
            if (hasCode(e, "NoSuchKey")) return false;
            throw new IOException("Could not check the resume object", e);
        } catch (MinioException | IllegalStateException e) {
            throw new IOException("Could not check the resume object", e);
        }
    }

    private static boolean hasCode(ErrorResponseException e, String code) {
        return e.errorResponse() != null && code.equals(e.errorResponse().code());
    }

    private static String validKey(String key) {
        return ResumeStorage.validated(key);
    }

    @Override
    public java.util.List<UUID> applicationKeys(String after, int limit) throws IOException {
        var keys = new java.util.ArrayList<UUID>();
        var query = io.minio.ListObjectsArgs.builder().bucket(settings.bucket()).prefix(APPLICATION_PREFIX)
                .startAfter(APPLICATION_PREFIX + after).recursive(true).maxKeys(limit).build();
        try {
            for (var result : client.listObjects(query)) {
                String key = validKey(result.get().objectName());
                keys.add(UUID.fromString(key.substring(APPLICATION_PREFIX.length())));
                if (keys.size() == limit) break;
            }
            return keys;
        } catch (Exception failure) {
            throw new IOException("Application object inventory unavailable", failure);
        }
    }

    @PreDestroy
    public void close() throws Exception {
        client.close();
    }
}
