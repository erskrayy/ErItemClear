package net.erskrayy.eritemclear.update;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class GithubApiTest {
    private final FakeTransport transport = new FakeTransport();
    private final Queue dispatcher = new Queue();
    private final Queue retries = new Queue();
    private final List<String> warnings = new ArrayList<>();
    private final GithubApi api = new GithubApi(URI.create("https://example.invalid/releases/latest"),
            transport, dispatcher::dispatch, retries::schedule, warnings::add,
            Clock.fixed(Instant.parse("2026-12-03T10:00:00Z"), ZoneOffset.UTC));

    @AfterEach
    void close() {
        api.close();
    }

    @Test
    void consumerExceptionMustNotCauseASecondDelivery() {
        AtomicInteger deliveries = new AtomicInteger();
        List<String> otherSubscriber = new ArrayList<>();
        api.getLatestVersion(version -> {
            deliveries.incrementAndGet();
            throw new IllegalStateException("consumer failed");
        });
        api.getLatestVersion(otherSubscriber::add);
        transport.complete(200, "{\"tag_name\":\"v2.0.0\"}");
        assertDoesNotThrow(dispatcher::runNext);
        assertEquals(1, deliveries.get());
        assertEquals(List.of("v2.0.0"), otherSubscriber);
        assertEquals(1, transport.requests.size());
        assertTrue(warnings.stream().anyMatch(message -> message.contains("consumer failed")));
    }

    @Test
    void concurrentSubscribersShareOneRequestAndReceiveOnlyOnDispatcher() {
        List<String> received = new ArrayList<>();
        api.getLatestVersion(received::add);
        api.getLatestVersion(received::add);
        assertTrue(api.isChecking());
        assertEquals(1, transport.requests.size());
        HttpRequest request = transport.requests.getFirst();
        assertEquals("/releases/latest", request.uri().getPath());
        assertEquals(Duration.ofSeconds(5), request.timeout().orElseThrow());
        assertEquals("application/vnd.github+json", request.headers().firstValue("Accept").orElseThrow());
        transport.complete(200, "{\"tag_name\":\"v2.0.0\"}");
        assertTrue(received.isEmpty());
        assertFalse(api.isChecking());
        dispatcher.runNext();
        assertEquals(List.of("v2.0.0", "v2.0.0"), received);
    }

    @Test
    void malformedJsonAndInvalidReleaseObjectsAreTerminal() {
        for (String body : List.of("{", "[]", "{}", "{\"tag_name\":null}",
                "{\"tag_name\":42}", "{\"tag_name\":\" \"}")) {
            List<String> received = new ArrayList<>();
            api.getLatestVersion(received::add);
            transport.complete(200, body);
            dispatcher.runNext();
            assertEquals(List.of("error"), received, body);
            assertEquals(0, retries.pending());
        }
    }

    @Test
    void nonJsonJavaScriptSyntaxIsRejectedInsteadOfAcceptingAReleaseTag() {
        for (String body : List.of("{'tag_name':'2.0.0'}", "{tag_name:\"2.0.0\"}",
                "/* comment */ {\"tag_name\":\"2.0.0\"}", "{\"tag_name\":\"2.0.0\"} trailing")) {
            List<String> received = new ArrayList<>();
            api.getLatestVersion(received::add);
            transport.complete(200, body);
            dispatcher.runNext();
            assertEquals(List.of("error"), received, body);
            assertEquals(0, retries.pending());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"True", "TRUE", "tRuE", "False", "FALSE", "fAlSe", "Null", "NULL", "nUlL"})
    void nonLowercaseJsonLiteralsAreTerminal(String literal) {
        List<String> received = new ArrayList<>();
        api.getLatestVersion(received::add);
        transport.complete(200, "{\"tag_name\":\"2.1.0\",\"draft\":" + literal + "}");
        assertTrue(received.isEmpty());
        dispatcher.runNext();
        assertEquals(List.of("error"), received);
        assertEquals("error", api.getStatus());
        assertEquals(0, retries.pending());
        assertEquals(1, warnings.size());
    }

    @ParameterizedTest(name = "raw control character {0}")
    @MethodSource("unescapedControlCharacters")
    void unescapedControlCharactersInJsonStringsAreTerminal(int character) {
        List<String> received = new ArrayList<>();
        api.getLatestVersion(received::add);
        transport.complete(200, "{\"tag_name\":\"2.1.0\",\"name\":\"one" + (char) character + "two\"}");
        assertTrue(received.isEmpty());
        dispatcher.runNext();
        assertEquals(List.of("error"), received);
        assertEquals("error", api.getStatus());
        assertEquals(0, retries.pending());
        assertEquals(1, warnings.size());
    }

    static IntStream unescapedControlCharacters() {
        return IntStream.range(0, 0x20);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\\'", "\\\n", "\\\r", "\\\t"})
    void nonJsonStringEscapesAreTerminal(String escape) {
        List<String> received = new ArrayList<>();
        api.getLatestVersion(received::add);
        transport.complete(200, "{\"tag_name\":\"2.1.0\",\"name\":\"one" + escape + "two\"}");
        dispatcher.runNext();
        assertEquals(List.of("error"), received);
        assertEquals(0, retries.pending());
    }

    @Test
    void validJsonEscapesLowercaseLiteralsAndWhitespaceAreAccepted() {
        StringBuilder controls = new StringBuilder();
        for (int character = 0; character < 0x20; character++) {
            controls.append(String.format("\\u%04x", character));
        }
        List<String> received = new ArrayList<>();
        api.getLatestVersion(received::add);
        transport.complete(200, "{\r\n\t\"tag_name\":\"2.1.0\",\"draft\":true,\"prerelease\":false,"
                + "\"metadata\":{\"empty\":null,\"number\":-1.25E+6,"
                + "\"name\":\"True FALSE Null \\\" \\\\ \\/ \\b\\f\\n\\r\\t" + controls + "\"}}");
        dispatcher.runNext();
        assertEquals(List.of("2.1.0"), received);
        assertEquals("success", api.getStatus());
        assertEquals(0, retries.pending());
        assertTrue(warnings.isEmpty());
    }

    @Test
    void closeSuppressesAlreadyQueuedDeliveryEvenIfDispatcherRunsIt() {
        api.getLatestVersion(value -> fail("delivery after close"));
        transport.complete(200, "{\"tag_name\":\"2.0.0\"}");
        api.close();
        assertTrue(dispatcher.tasks.getFirst().cancelled);
        assertDoesNotThrow(dispatcher.tasks.getFirst().action::run);
    }

    @Test
    void notFoundIsTerminalAndAnotherCheckCanRecover() {
        List<String> received = new ArrayList<>();
        api.getLatestVersion(received::add);
        transport.complete(404, "not found");
        dispatcher.runNext();
        assertEquals("error", api.getStatus());
        assertEquals(0, retries.pending());
        api.getLatestVersion(received::add);
        transport.complete(200, "{\"tag_name\":\"2.0.0\"}");
        dispatcher.runNext();
        assertEquals(List.of("error", "2.0.0"), received);
    }

    @Test
    void transientHttpAndIoFailuresRetryAtMostTwiceAndRecover() {
        List<String> received = new ArrayList<>();
        api.getLatestVersion(received::add);
        transport.complete(500, "unavailable");
        assertEquals("retrying", api.getStatus());
        assertTrue(received.isEmpty());
        retries.runNext();
        transport.fail(new IOException("offline"));
        retries.runNext();
        transport.complete(200, "{\"tag_name\":\"2.0.0\"}");
        dispatcher.runNext();
        assertEquals(3, transport.requests.size());
        assertEquals(List.of("2.0.0"), received);
    }

    @Test
    void retryBudgetEndsInExactlyOneErrorPerSubscriber() {
        List<String> received = new ArrayList<>();
        api.getLatestVersion(received::add);
        for (int attempt = 0; attempt < 3; attempt++) {
            transport.complete(503, "unavailable");
            if (attempt < 2) retries.runNext();
        }
        dispatcher.runNext();
        assertEquals(List.of("error"), received);
        assertEquals(3, transport.requests.size());
        assertEquals(0, retries.pending());
        assertFalse(api.isChecking());
    }

    @Test
    void retryAfterSecondsAndHttpDateAreBoundedWithoutSleeping() {
        api.getLatestVersion(value -> { });
        transport.complete(429, "limited", "9999999999999999999999999999");
        assertEquals(Duration.ofSeconds(30), retries.tasks.getLast().delay);
        retries.runNext();
        transport.complete(429, "limited", "Thu, 3 Dec 2026 10:00:12 GMT");
        assertEquals(Duration.ofSeconds(12), retries.tasks.getLast().delay);
        assertEquals(2, transport.requests.size());
    }

    @Test
    void negativeOrInvalidRetryAfterUsesBoundedBackoff() {
        api.getLatestVersion(value -> { });
        transport.complete(429, "limited", "-10");
        assertEquals(Duration.ofSeconds(1), retries.tasks.getLast().delay);
        retries.runNext();
        transport.complete(429, "limited", "nonsense");
        assertEquals(Duration.ofSeconds(2), retries.tasks.getLast().delay);
    }

    @Test
    void oversizedResponseAndNonIoFailureDoNotRetry() {
        List<String> received = new ArrayList<>();
        api.getLatestVersion(received::add);
        transport.complete(200, "я".repeat(32_769));
        dispatcher.runNext();
        api.getLatestVersion(received::add);
        transport.fail(new IllegalArgumentException("bad request"));
        dispatcher.runNext();
        assertEquals(List.of("error", "error"), received);
        assertEquals(0, retries.pending());
    }

    @Test
    void closeCancelsInFlightRequestAndIgnoresUncancellableLateCompletion() {
        List<String> received = new ArrayList<>();
        transport.ignoreCancellation = true;
        api.getLatestVersion(received::add);
        api.close();
        transport.complete(500, "unavailable");
        api.getLatestVersion(received::add);
        assertTrue(received.isEmpty());
        assertEquals(0, retries.pending());
        assertEquals(0, dispatcher.pending());
        assertEquals(1, transport.requests.size());
        assertTrue(transport.closed);
        assertEquals("closed", api.getStatus());
    }

    @Test
    void closeCancelsFutureAndPendingRetryEvenIfCancelledTaskStillRuns() {
        api.getLatestVersion(value -> fail("delivery after close"));
        transport.complete(500, "unavailable");
        api.close();
        assertTrue(retries.tasks.getFirst().cancelled);
        retries.tasks.getFirst().action.run();
        assertEquals(1, transport.requests.size());

        FakeTransport other = new FakeTransport();
        try (GithubApi checking = new GithubApi(URI.create("https://example.invalid"), other,
                dispatcher::dispatch, retries::schedule, warnings::add, Clock.systemUTC())) {
            checking.getLatestVersion(value -> fail("delivery after cancellation"));
            checking.close();
            assertTrue(other.futures.getFirst().isCancelled());
        }
    }

    @Test
    void cancellationDiscardsQueuedDeliveryAndAllowsANewGeneration() {
        List<String> received = new ArrayList<>();
        api.getLatestVersion(received::add);
        transport.complete(200, "{\"tag_name\":\"1.0.0\"}");
        api.cancel();
        api.getLatestVersion(received::add);
        transport.complete(200, "{\"tag_name\":\"2.0.0\"}");
        dispatcher.tasks.getFirst().action.run();
        dispatcher.runNext();
        assertEquals(List.of("2.0.0"), received);
    }

    @Test
    void staleCompletionCannotFinishOrRetryTheNewGeneration() {
        List<String> received = new ArrayList<>();
        transport.ignoreCancellation = true;
        api.getLatestVersion(received::add);
        CompletableFuture<GithubApi.Response> old = transport.futures.getFirst();
        api.cancel();
        api.getLatestVersion(received::add);
        transport.complete(200, "{\"tag_name\":\"2.0.0\"}");
        old.complete(new GithubApi.Response(500, "old failure", null));
        dispatcher.runNext();
        assertEquals(List.of("2.0.0"), received);
        assertEquals(0, retries.pending());
        assertEquals("success", api.getStatus());
    }

    @Test
    void aNewCheckDoesNotDiscardEarlierSubscribersAwaitingDelivery() {
        List<String> received = new ArrayList<>();
        api.getLatestVersion(received::add);
        transport.complete(200, "{\"tag_name\":\"1.0.0\"}");
        api.getLatestVersion(received::add);
        transport.complete(200, "{\"tag_name\":\"2.0.0\"}");
        dispatcher.runNext();
        dispatcher.runNext();
        assertEquals(List.of("1.0.0", "2.0.0"), received);
    }

    private static final class FakeTransport implements GithubApi.Transport {
        final List<HttpRequest> requests = new ArrayList<>();
        final List<CompletableFuture<GithubApi.Response>> futures = new ArrayList<>();
        boolean ignoreCancellation;
        boolean closed;

        @Override
        public CompletableFuture<GithubApi.Response> send(HttpRequest request) {
            requests.add(request);
            CompletableFuture<GithubApi.Response> future = ignoreCancellation
                    ? new CompletableFuture<>() {
                        @Override public boolean cancel(boolean interrupt) { return false; }
                    } : new CompletableFuture<>();
            futures.add(future);
            return future;
        }

        void complete(int status, String body) { complete(status, body, null); }
        void complete(int status, String body, String retryAfter) {
            futures.getLast().complete(new GithubApi.Response(status, body, retryAfter));
        }
        void fail(Throwable failure) { futures.getLast().completeExceptionally(failure); }
        @Override public void close() { closed = true; }
    }

    static final class Queue {
        final List<Task> tasks = new ArrayList<>();
        GithubApi.Cancellable dispatch(Runnable action) { return schedule(action, Duration.ZERO); }
        GithubApi.Cancellable schedule(Runnable action, Duration delay) {
            Task task = new Task(action, delay);
            tasks.add(task);
            return () -> task.cancelled = true;
        }
        int pending() { return (int) tasks.stream().filter(t -> !t.cancelled && !t.ran).count(); }
        void runNext() {
            Task task = tasks.stream().filter(t -> !t.cancelled && !t.ran).findFirst().orElseThrow();
            task.ran = true;
            task.action.run();
        }
        static final class Task {
            final Runnable action;
            final Duration delay;
            boolean cancelled;
            boolean ran;
            Task(Runnable action, Duration delay) { this.action = action; this.delay = delay; }
        }
    }
}
