package net.erskrayy.eritemclear.update;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.io.StringReader;
import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

/** One cancellable check, shared by concurrent subscribers. Only delivery uses Bukkit. */
public class GithubApi implements AutoCloseable {
    public static final int MAX_RESPONSE_BYTES = 64 * 1024;
    public static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final Duration MAX_RETRY_DELAY = Duration.ofSeconds(30);
    private static final Cancellable NONE = () -> { };
    private static final TypeAdapter<JsonElement> JSON = new Gson().getAdapter(JsonElement.class);

    @FunctionalInterface
    public interface Cancellable { void cancel(); }

    @FunctionalInterface
    public interface Dispatcher { Cancellable dispatch(Runnable action); }

    @FunctionalInterface
    public interface RetryScheduler extends AutoCloseable {
        Cancellable schedule(Runnable action, Duration delay);
        @Override default void close() { }
    }

    public interface Transport extends AutoCloseable {
        CompletableFuture<Response> send(HttpRequest request);
        @Override default void close() { }
    }

    public record Response(int statusCode, String body, String retryAfter) { }

    private final Object lock = new Object();
    private final URI endpoint;
    private final Transport transport;
    private final Dispatcher dispatcher;
    private final RetryScheduler retries;
    private final Consumer<String> warning;
    private final Clock clock;
    private final Set<Delivery> deliveries = new HashSet<>();
    private Check active;
    private long generation;
    private boolean closed;
    private String status = "idle";

    public GithubApi(JavaPlugin plugin, String repo) {
        this(URI.create("https://api.github.com/repos/" + repo + "/releases/latest"),
                new HttpTransport(), action -> {
                    var task = plugin.getServer().getScheduler().runTask(plugin, action);
                    return task::cancel;
                }, new ExecutorScheduler("ErItemClear-update-retry"),
                message -> plugin.getLogger().warning(message), Clock.systemUTC());
    }

    /** Dependencies are owned by this instance and closed with it. */
    public GithubApi(URI endpoint, Transport transport, Dispatcher dispatcher,
                     RetryScheduler retries, Consumer<String> warning, Clock clock) {
        this.endpoint = Objects.requireNonNull(endpoint);
        this.transport = Objects.requireNonNull(transport);
        this.dispatcher = Objects.requireNonNull(dispatcher);
        this.retries = Objects.requireNonNull(retries);
        this.warning = Objects.requireNonNull(warning);
        this.clock = Objects.requireNonNull(clock);
    }

    /** Errors use the legacy "error" sentinel; cancelled/closed checks have no delivery. */
    public void getLatestVersion(Consumer<String> consumer) {
        Objects.requireNonNull(consumer);
        Check check;
        synchronized (lock) {
            if (closed) return;
            if (active != null) {
                active.subscribers.add(consumer);
                return;
            }
            check = new Check(generation);
            check.subscribers.add(consumer);
            active = check;
            status = "checking";
        }
        start(check);
    }

    private boolean current(Check check) {
        return !closed && active == check && check.generation == generation;
    }

    private void start(Check check) {
        synchronized (lock) {
            if (!current(check)) return;
            check.retry = NONE;
            status = "checking";
        }
        CompletableFuture<Response> future;
        try {
            future = Objects.requireNonNull(transport.send(HttpRequest.newBuilder(endpoint)
                    .timeout(TIMEOUT).header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "ErItemClear-UpdateChecker").GET().build()));
        } catch (RuntimeException failure) {
            completed(check, null, failure);
            return;
        }
        synchronized (lock) {
            if (!current(check)) {
                future.cancel(true);
                return;
            }
            check.inFlight = future;
        }
        future.whenComplete((response, failure) -> completed(check, response, failure));
    }

    private void completed(Check check, Response response, Throwable failure) {
        synchronized (lock) {
            if (!current(check)) return;
            check.inFlight = null;
        }
        Throwable cause = unwrap(failure);
        boolean temporary = cause instanceof IOException
                && !(cause instanceof HttpTransport.ResponseTooLargeException);
        if (cause == null && response != null) {
            temporary = response.statusCode() == 429
                    || response.statusCode() >= 500 && response.statusCode() <= 599;
        }
        if (temporary) {
            Duration delay;
            synchronized (lock) {
                if (!current(check)) return;
                if (check.retryCount < 2) {
                    delay = retryDelay(response == null ? null : response.retryAfter(), check.retryCount++);
                    status = "retrying";
                } else {
                    delay = null;
                }
            }
            if (delay != null) {
                scheduleRetry(check, delay);
                return;
            }
        }
        if (cause != null || response == null || response.statusCode() != 200) {
            finish(check, "error", cause != null ? cause.toString()
                    : "GitHub HTTP " + (response == null ? "missing response" : response.statusCode()));
            return;
        }
        String latest;
        try {
            if (response.body() == null
                    || response.body().getBytes(StandardCharsets.UTF_8).length > MAX_RESPONSE_BYTES) {
                throw new IllegalArgumentException("GitHub response exceeds 64 KiB or has no body");
            }
            JsonElement document;
            // Older Gson's non-lenient reader still accepts non-JSON literals and string syntax.
            validateJsonLexemes(response.body());
            // Read the adapter directly: JsonParser would enable further lenient syntax.
            try (JsonReader reader = new JsonReader(new StringReader(response.body()))) {
                document = JSON.read(reader);
                if (reader.peek() != JsonToken.END_DOCUMENT) {
                    throw new IllegalArgumentException("Trailing data in GitHub response");
                }
            }
            JsonElement tag = document.getAsJsonObject().get("tag_name");
            if (tag == null || !tag.isJsonPrimitive() || !tag.getAsJsonPrimitive().isString()
                    || tag.getAsString().isBlank()) {
                throw new IllegalArgumentException("GitHub release has no string tag_name");
            }
            latest = tag.getAsString();
        } catch (RuntimeException | IOException invalid) {
            finish(check, "error", "Некорректный ответ GitHub: " + invalid.getMessage());
            return;
        }
        finish(check, latest, null);
    }

    /** Complements JsonReader's structural validation on Gson shipped with Paper 1.21.1. */
    private static void validateJsonLexemes(String body) {
        boolean quoted = false;
        for (int index = 0; index < body.length(); index++) {
            char character = body.charAt(index);
            if (quoted) {
                if (character < 0x20) {
                    throw new IllegalArgumentException("Unescaped control character in JSON string");
                }
                if (character == '\\') {
                    if (++index >= body.length() || "\"\\/bfnrtu".indexOf(body.charAt(index)) < 0) {
                        throw new IllegalArgumentException("Invalid JSON string escape");
                    }
                } else if (character == '"') {
                    quoted = false;
                }
            } else if (character == '"') {
                quoted = true;
            } else {
                String literal = switch (character) {
                    case 't', 'T' -> "true";
                    case 'f', 'F' -> "false";
                    case 'n', 'N' -> "null";
                    default -> null;
                };
                if (literal != null) {
                    if (!body.startsWith(literal, index)) {
                        throw new IllegalArgumentException("JSON literals must be lowercase");
                    }
                    index += literal.length() - 1;
                }
            }
        }
    }

    private void scheduleRetry(Check check, Duration delay) {
        synchronized (lock) {
            if (!current(check)) return;
            try {
                Cancellable scheduled = retries.schedule(() -> start(check), delay);
                if (current(check) && status.equals("retrying")) check.retry = scheduled;
                else scheduled.cancel();
            } catch (RuntimeException failure) {
                finish(check, "error", "Не удалось запланировать повтор: " + failure.getMessage());
            }
        }
    }

    private Duration retryDelay(String value, int retryCount) {
        if (value != null) {
            String trimmed = value.trim();
            if (trimmed.matches("[0-9]+")) {
                BigInteger seconds = new BigInteger(trimmed).min(BigInteger.valueOf(MAX_RETRY_DELAY.toSeconds()));
                return Duration.ofSeconds(seconds.longValue());
            }
            try {
                Duration delay = Duration.between(clock.instant(),
                        ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
                if (delay.isNegative()) return Duration.ZERO;
                return delay.compareTo(MAX_RETRY_DELAY) > 0 ? MAX_RETRY_DELAY : delay;
            } catch (DateTimeParseException ignored) { }
        }
        return Duration.ofSeconds(1L << retryCount);
    }

    private void finish(Check check, String result, String error) {
        Delivery delivery;
        synchronized (lock) {
            if (!current(check)) return;
            active = null;
            status = error == null ? "success" : "error";
            delivery = new Delivery(check.generation, List.copyOf(check.subscribers), result);
            check.subscribers.clear();
            deliveries.add(delivery);
        }
        if (error != null) warn("Не удалось проверить обновления: " + error);
        synchronized (lock) {
            if (closed || generation != delivery.generation || !deliveries.contains(delivery)) return;
            try {
                Cancellable scheduled = dispatcher.dispatch(() -> deliver(delivery));
                if (deliveries.contains(delivery)) delivery.task = scheduled;
                else scheduled.cancel();
            } catch (RuntimeException failure) {
                deliveries.remove(delivery);
                warn("Не удалось доставить результат проверки: " + failure.getMessage());
            }
        }
    }

    private void deliver(Delivery delivery) {
        synchronized (lock) {
            if (!deliveries.remove(delivery) || closed || generation != delivery.generation) return;
            for (Consumer<String> subscriber : delivery.subscribers) {
                if (closed || generation != delivery.generation) return;
                try {
                    subscriber.accept(delivery.result);
                } catch (RuntimeException failure) {
                    warn("Ошибка обработчика обновлений: " + failure.getMessage());
                }
            }
        }
    }

    private void warn(String message) {
        try { warning.accept(message); } catch (RuntimeException ignored) { }
    }

    private static Throwable unwrap(Throwable failure) {
        while ((failure instanceof CompletionException || failure instanceof ExecutionException)
                && failure.getCause() != null) failure = failure.getCause();
        return failure;
    }

    public boolean isChecking() { synchronized (lock) { return active != null; } }
    public String getStatus() { synchronized (lock) { return status; } }

    /** Invalidates pending work while keeping the transport available for a subsequent check. */
    public void cancel() {
        synchronized (lock) {
            invalidate();
            if (!closed) status = "idle";
        }
    }

    private void invalidate() {
        generation++;
        Check previous = active;
        active = null;
        if (previous != null) {
            previous.subscribers.clear();
            previous.retry.cancel();
            if (previous.inFlight != null) previous.inFlight.cancel(true);
        }
        for (Delivery delivery : deliveries) delivery.task.cancel();
        deliveries.clear();
    }

    @Override
    public void close() {
        synchronized (lock) {
            if (closed) return;
            closed = true;
            status = "closed";
            invalidate();
        }
        try { transport.close(); } finally { retries.close(); }
    }

    private static final class Check {
        final long generation;
        final List<Consumer<String>> subscribers = new ArrayList<>();
        CompletableFuture<Response> inFlight;
        Cancellable retry = NONE;
        int retryCount;
        Check(long generation) { this.generation = generation; }
    }

    private static final class Delivery {
        final long generation;
        final List<Consumer<String>> subscribers;
        final String result;
        Cancellable task = NONE;
        Delivery(long generation, List<Consumer<String>> subscribers, String result) {
            this.generation = generation;
            this.subscribers = subscribers;
            this.result = result;
        }
    }
}
