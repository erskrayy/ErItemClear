package net.erskrayy.eritemclear;

import net.erskrayy.eritemclear.update.GithubApi;
import org.bukkit.Bukkit;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

// Run in the isolated Gradle test worker: HTTPS is replaced with an in-memory response.
class UpdateHypothesisProbeTest extends ItemTestSupport {
    static {
        URL.setURLStreamHandlerFactory(protocol -> protocol.equals("https") ? new URLStreamHandler() {
            @Override
            protected URLConnection openConnection(URL url) {
                return new HttpURLConnection(url) {
                    @Override public void disconnect() { }
                    @Override public boolean usingProxy() { return false; }
                    @Override public void connect() { }
                    @Override public int getResponseCode() { return 200; }
                    @Override public InputStream getInputStream() {
                        return new ByteArrayInputStream("[{\"tag_name\":\"v2\"}]".getBytes(StandardCharsets.UTF_8));
                    }
                };
            }
        } : null);
    }

    @Test
    void consumerExceptionMustNotCauseASecondDelivery() {
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(1)).run();
            return null;
        }).when(scheduler).runTaskAsynchronously(eq(plugin), any(Runnable.class));
        AtomicInteger deliveries = new AtomicInteger();
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
            assertThrows(IllegalStateException.class, () -> new GithubApi(plugin, "owner/repo")
                    .getLatestVersion(version -> {
                        deliveries.incrementAndGet();
                        throw new IllegalStateException("consumer failed");
                    }));
        }
        assertEquals(1, deliveries.get(), "a callback failure is not a second HTTP result");
    }
}
