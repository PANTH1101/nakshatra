package com.nakshatra.resume.storage;

import io.minio.GetObjectArgs;
import io.minio.GetObjectResponse;
import io.minio.MinioAsyncClient;
import io.minio.errors.ErrorResponseException;
import java.io.EOFException;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import okhttp3.Call;
import okhttp3.ConnectionPool;
import okhttp3.EventListener;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;

/** The signed application source read uses its own per-attempt wire guard. */
final class MinioApplicationSource {
    private final MinioResumeStorageService.Settings settings;
    private final OkHttpClient shared;
    private final BucketRegion bucketRegion;

    MinioApplicationSource(MinioResumeStorageService.Settings settings, OkHttpClient shared) {
        this.settings = settings;
        this.shared = shared;
        // Region discovery is cached by the SDK. A cache miss uses no idle connections.
        this.bucketRegion = new BucketRegion(builder(shared.newBuilder().connectionPool(oneShotPool()).build()).build());
    }

    private MinioAsyncClient.Builder builder(OkHttpClient http) {
        return MinioAsyncClient.builder().endpoint(settings.endpoint().toString())
                .credentials(settings.accessKey(), settings.secretKey()).httpClient(http, false);
    }

    private static ConnectionPool oneShotPool() {
        return new ConnectionPool(0, 1, TimeUnit.SECONDS);
    }

    InputStream open(String object, boolean fresh, Duration remaining) throws IOException {
        long allowance = Math.min(settings.requestTimeout().toNanos(), remaining.toNanos());
        long started = System.nanoTime();
        var wire = new SourceExchange(object);
        CompletableFuture<GetObjectResponse> pending = null;
        try {
            String region = bucketRegion.lookup(settings.bucket()).get(budget(allowance, started), TimeUnit.NANOSECONDS);
            var http = shared.newBuilder().addNetworkInterceptor(wire).eventListener(wire)
                    .callTimeout(Duration.ofMillis(Math.max(1, TimeUnit.NANOSECONDS.toMillis(budget(allowance, started)))));
            if (fresh) http.connectionPool(oneShotPool());
            try (var reader = builder(http.build()).region(region).build()) {
                pending = reader.getObject(GetObjectArgs.builder().bucket(settings.bucket()).object(object).build());
                return pending.get(budget(allowance, started), TimeUnit.NANOSECONDS);
            }
        } catch (InterruptedException failure) {
            abandon(wire, pending);
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Application source read interrupted");
        } catch (TimeoutException failure) {
            abandon(wire, pending);
            throw new InterruptedIOException("Application source read deadline reached");
        } catch (ExecutionException failure) {
            if (wire.headerEof() && !(failure.getCause() instanceof ErrorResponseException)
                    && !Thread.currentThread().isInterrupted()) throw new ResumeStorage.SourceHeaderEof();
            if (failure.getCause() instanceof ErrorResponseException response && response.errorResponse() != null
                    && "NoSuchKey".equals(response.errorResponse().code())) {
                throw new FileNotFoundException("Resume object is missing");
            }
            throw new IOException("Could not open application source");
        }
    }

    private static long budget(long allowance, long started) throws TimeoutException, InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        long left = allowance - (System.nanoTime() - started);
        if (left <= 0) throw new TimeoutException();
        return left;
    }

    private static void abandon(SourceExchange wire, CompletableFuture<GetObjectResponse> pending) {
        wire.cancel();
        if (pending != null) {
            pending.thenAccept(stream -> {
                try {
                    stream.close();
                } catch (IOException ignored) {
                    // The canceled call cannot publish this stream.
                }
            });
        }
    }

    private static final class BucketRegion extends MinioAsyncClient {
        BucketRegion(MinioAsyncClient client) { super(client); }

        CompletableFuture<String> lookup(String bucket) { return getRegion(bucket, null); }
    }

    private static final class SourceExchange extends EventListener implements Interceptor {
        private final String object;
        private Call dispatched;
        private boolean canceled;
        private boolean sentHeaders;
        private boolean receivedHeaders;
        private volatile boolean headerEof;

        SourceExchange(String object) { this.object = object; }

        @Override
        public Response intercept(Chain chain) throws IOException {
            var request = chain.request();
            synchronized (this) {
                if (canceled || dispatched != null || !"GET".equals(request.method())
                        || request.url().query() != null || !object.equals(request.url().pathSegments().getLast())) {
                    throw new IOException("Application source dispatch refused");
                }
                dispatched = chain.call();
            }
            try {
                return chain.proceed(request);
            } catch (IOException failure) {
                headerEof = chain.connection() != null && chain.connection().protocol() == Protocol.HTTP_1_1
                        && sentHeaders && !receivedHeaders && !chain.call().isCanceled()
                        && !(failure instanceof InterruptedIOException)
                        && (failure instanceof EOFException || failure.getCause() instanceof EOFException);
                throw failure;
            }
        }

        @Override
        public void requestHeadersEnd(Call call, Request request) { sentHeaders = true; }

        @Override
        // OkHttp 5.5.1 emits this after parsing a header block, including interim responses.
        public void responseHeadersStart(Call call) { receivedHeaders = true; }

        synchronized boolean headerEof() {
            if (canceled || dispatched == null || dispatched.isCanceled()) return false;
            return headerEof;
        }

        synchronized void cancel() {
            canceled = true;
            if (dispatched != null) dispatched.cancel();
        }
    }
}
