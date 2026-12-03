package net.erskrayy.eritemclear.update;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;

/** Java HttpClient adapter with a deadline covering headers AND streaming body. */
public final class HttpTransport implements GithubApi.Transport {
    private final HttpClient client;
    private final GithubApi.RetryScheduler deadlines;
    private final Set<CompletableFuture<GithubApi.Response>> pending = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean closed = new AtomicBoolean();

    public HttpTransport() {
        this(HttpClient.newBuilder().connectTimeout(GithubApi.TIMEOUT).build(),
                new ExecutorScheduler("ErItemClear-update-timeout"));
    }

    public HttpTransport(HttpClient client, GithubApi.RetryScheduler deadlines) {
        this.client = java.util.Objects.requireNonNull(client);
        this.deadlines = java.util.Objects.requireNonNull(deadlines);
    }

    @Override
    public CompletableFuture<GithubApi.Response> send(HttpRequest request) {
        CompletableFuture<GithubApi.Response> result = new CompletableFuture<>();
        pending.add(result);
        result.whenComplete((value, failure) -> pending.remove(result));
        if (closed.get()) {
            result.cancel(true);
            return result;
        }
        try {
            CompletableFuture<HttpResponse<String>> raw = client.sendAsync(request,
                    info -> new LimitedBodySubscriber());
            // Register cancellation before scheduling the deadline: either can complete immediately.
            result.whenComplete((value, failure) -> {
                if (failure != null) raw.cancel(true);
            });
            GithubApi.Cancellable timeout = deadlines.schedule(() -> result.completeExceptionally(
                    new HttpTimeoutException("GitHub response exceeded 5 seconds")), GithubApi.TIMEOUT);
            result.whenComplete((value, failure) -> timeout.cancel());
            raw.whenComplete((response, failure) -> {
                if (failure != null) result.completeExceptionally(failure);
                else result.complete(new GithubApi.Response(response.statusCode(), response.body(),
                        response.headers().firstValue("Retry-After").orElse(null)));
            });
        } catch (RuntimeException failure) {
            result.completeExceptionally(failure);
        }
        return result;
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        for (var future : pending) future.cancel(true);
        // HttpClient.close() can block the server thread; shutdownNow() initiates cancellation.
        try { client.shutdownNow(); } finally { deadlines.close(); }
    }

    public static final class ResponseTooLargeException extends IOException {
        private ResponseTooLargeException() { super("GitHub response exceeds 64 KiB"); }
    }

    private static final class LimitedBodySubscriber implements HttpResponse.BodySubscriber<String> {
        private final CompletableFuture<String> body = new CompletableFuture<>();
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private Flow.Subscription subscription;

        @Override public CompletionStage<String> getBody() { return body; }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            if (this.subscription != null) {
                subscription.cancel();
                return;
            }
            this.subscription = subscription;
            subscription.request(1);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            if (body.isDone()) return;
            for (ByteBuffer buffer : buffers) {
                if (buffer.remaining() > GithubApi.MAX_RESPONSE_BYTES - bytes.size()) {
                    body.completeExceptionally(new ResponseTooLargeException());
                    subscription.cancel();
                    return;
                }
                byte[] chunk = new byte[buffer.remaining()];
                buffer.get(chunk);
                bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }

        @Override public void onError(Throwable failure) { body.completeExceptionally(failure); }
        @Override public void onComplete() { body.complete(bytes.toString(StandardCharsets.UTF_8)); }
    }
}
