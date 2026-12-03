package net.erskrayy.eritemclear.update;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class HttpTransportTest {
    @Test
    void javaHttpClientReadsLatestObjectAndStatusHeadersFromLocalServer() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> path = new AtomicReference<>();
        server.createContext("/releases/latest", exchange -> {
            path.set(exchange.getRequestURI().getPath());
            byte[] body = "{\"tag_name\":\"v2.0.0\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Retry-After", "7");
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        });
        server.start();
        try (HttpTransport transport = new HttpTransport()) {
            GithubApi.Response response = transport.send(request(server)).get(5, TimeUnit.SECONDS);
            assertEquals(200, response.statusCode());
            assertEquals("{\"tag_name\":\"v2.0.0\"}", response.body());
            assertEquals("7", response.retryAfter());
            assertEquals("/releases/latest", path.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void bodyLimitIsInBytesAndEnforcedForChunkedResponses() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/releases/latest", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (var output = exchange.getResponseBody()) {
                output.write("я".repeat(32_769).getBytes(StandardCharsets.UTF_8));
            }
        });
        server.start();
        try (HttpTransport transport = new HttpTransport()) {
            ExecutionException failure = assertThrows(ExecutionException.class,
                    () -> transport.send(request(server)).get(5, TimeUnit.SECONDS));
            assertInstanceOf(HttpTransport.ResponseTooLargeException.class, failure.getCause());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void responseAtExactlyTheByteLimitIsAccepted() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String body = "x".repeat(65_536);
        server.createContext("/releases/latest", exchange -> {
            byte[] data = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, data.length);
            try (var output = exchange.getResponseBody()) { output.write(data); }
        });
        server.start();
        try (HttpTransport transport = new HttpTransport()) {
            assertEquals(body, transport.send(request(server)).get(5, TimeUnit.SECONDS).body());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void readDeadlineCancelsTheUnderlyingRequestWithoutWaitingForBody() {
        HttpClient client = mock(HttpClient.class);
        GithubApiTest.Queue deadlines = new GithubApiTest.Queue();
        CompletableFuture<HttpResponse<String>> pending = new CompletableFuture<>();
        when(client.sendAsync(any(HttpRequest.class), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(pending);
        try (HttpTransport transport = new HttpTransport(client, deadlines::schedule)) {
            CompletableFuture<GithubApi.Response> response = transport.send(HttpRequest.newBuilder(
                    URI.create("https://example.invalid")).timeout(Duration.ofSeconds(5)).build());
            assertEquals(Duration.ofSeconds(5), deadlines.tasks.getFirst().delay);
            deadlines.runNext();
            assertInstanceOf(HttpTimeoutException.class,
                    assertThrows(java.util.concurrent.CompletionException.class, response::join).getCause());
            assertTrue(pending.isCancelled());
        }
        verify(client).shutdownNow();
    }

    @Test
    void cancellationPropagatesToHttpClientAndCancelsReadDeadline() {
        HttpClient client = mock(HttpClient.class);
        GithubApiTest.Queue deadlines = new GithubApiTest.Queue();
        CompletableFuture<HttpResponse<String>> pending = new CompletableFuture<>();
        when(client.sendAsync(any(HttpRequest.class), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(pending);
        try (HttpTransport transport = new HttpTransport(client, deadlines::schedule)) {
            CompletableFuture<GithubApi.Response> response = transport.send(HttpRequest.newBuilder(
                    URI.create("https://example.invalid")).build());
            response.cancel(true);
            assertTrue(pending.isCancelled());
            assertEquals(0, deadlines.pending());
        }
    }

    private HttpRequest request(HttpServer server) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getAddress().getPort()
                + "/releases/latest")).timeout(Duration.ofSeconds(5)).build();
    }
}
