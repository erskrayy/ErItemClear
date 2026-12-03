package net.erskrayy.eritemclear.service;

import io.papermc.paper.plugin.configuration.PluginMeta;
import net.erskrayy.eritemclear.BetterItemClear;
import net.erskrayy.eritemclear.update.GithubApi;
import net.erskrayy.eritemclear.config.Settings;
import org.bukkit.configuration.file.YamlConfiguration;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Server;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class UpdateAlertTest {
    private final BetterItemClear plugin = mock(BetterItemClear.class);
    private final GithubApi api = mock(GithubApi.class);
    private final BukkitScheduler scheduler = mock(BukkitScheduler.class);
    private final ConsoleCommandSender console = mock(ConsoleCommandSender.class);
    private final Player player = mock(Player.class);
    private final List<Consumer<String>> callbacks = new ArrayList<>();
    private final List<Runnable> deliveries = new ArrayList<>();
    private final List<BukkitTask> tasks = new ArrayList<>();
    private final PluginMeta meta = mock(PluginMeta.class);

    @BeforeEach
    void setup() {
        Server server = mock(Server.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getPluginMeta()).thenReturn(meta);
        when(plugin.getLogger()).thenReturn(Logger.getLogger("UpdateAlertTest"));
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getSettings()).thenReturn(new Settings(plugin));
        when(meta.getVersion()).thenReturn("1.9.9");
        when(server.getScheduler()).thenReturn(scheduler);
        when(server.getConsoleSender()).thenReturn(console);
        when(player.hasPermission("eritemclear.admin")).thenReturn(true);
        when(player.isOnline()).thenReturn(true);
        doAnswer(invocation -> { callbacks.add(invocation.getArgument(0)); return null; })
                .when(api).getLatestVersion(any());
        doAnswer(invocation -> {
            deliveries.add(invocation.getArgument(1));
            BukkitTask task = mock(BukkitTask.class);
            tasks.add(task);
            return task;
        }).when(scheduler).runTaskLater(eq(plugin), any(Runnable.class), eq(40L));
    }

    @Test
    void newerStableVersionUsesPluginMetaAndNotifiesAnOnlineAdmin() {
        try (UpdateAlert alert = new UpdateAlert(plugin, api)) {
            alert.check();
            alert.check();
            assertEquals(1, callbacks.size());
            callbacks.getFirst().accept("v2.0.0");
            assertEquals("available: v2.0.0", alert.getStatus());
            alert.notifyIfAvailable(player);
            verify(player, never()).sendMessage(any(Component.class));
            deliveries.getFirst().run();
            ArgumentCaptor<Component> message = ArgumentCaptor.forClass(Component.class);
            verify(player).sendMessage(message.capture());
            String plain = PlainTextComponentSerializer.plainText().serialize(message.getValue());
            assertTrue(plain.contains("v2.0.0"));
            assertTrue(plain.contains("1.9.9"));
        }
        verify(api).close();
    }

    @Test
    void equalOlderPrereleaseAndInvalidTagsDoNotNotify() {
        try (UpdateAlert alert = new UpdateAlert(plugin, api)) {
            for (String latest : List.of("1.9.9", "1.0.0", "2.0.0-rc.1", "<red>99.0.0")) {
                alert.check();
                callbacks.getLast().accept(latest);
                alert.notifyIfAvailable(player);
            }
            assertTrue(deliveries.isEmpty());
            verify(console, never()).sendMessage(argThat((Component c) ->
                    PlainTextComponentSerializer.plainText().serialize(c).contains("Доступна новая версия")));
        }
    }

    @Test
    void developmentInstallationNeverSuggestsStableUpgrade() {
        for (String current : List.of("2.0.0-dev", "2.0.0-rc.1", "2.0.0+DEV")) {
            when(meta.getVersion()).thenReturn(current);
            try (UpdateAlert alert = new UpdateAlert(plugin, api)) {
                alert.check();
                callbacks.getLast().accept("3.0.0");
                alert.notifyIfAvailable(player);
                assertTrue(deliveries.isEmpty());
            }
        }
    }

    @Test
    void disablingCancelsOldRequestAndQueuedPlayerMessageAndCanBeReenabled() {
        try (UpdateAlert alert = new UpdateAlert(plugin, api)) {
            alert.check();
            Consumer<String> stale = callbacks.getFirst();
            stale.accept("2.0.0");
            alert.notifyIfAvailable(player);
            alert.setEnabled(false);
            verify(api).cancel();
            verify(tasks.getFirst()).cancel();
            deliveries.getFirst().run();
            assertEquals("disabled", alert.getStatus());
            alert.check();
            assertEquals(1, callbacks.size());
            alert.setEnabled(true);
            alert.check();
            stale.accept("9.0.0");
            callbacks.getLast().accept("2.1.0");
            assertEquals("available: 2.1.0", alert.getStatus());
            verify(player, never()).sendMessage(any(Component.class));
        }
    }

    @Test
    void closeSuppressesCallbacksAndDelayedMessagesAndIsIdempotent() {
        UpdateAlert alert = new UpdateAlert(plugin, api);
        alert.check();
        callbacks.getFirst().accept("2.0.0");
        alert.notifyIfAvailable(player);
        alert.close();
        alert.close();
        callbacks.getFirst().accept("9.0.0");
        deliveries.getFirst().run();
        alert.setEnabled(true);
        alert.check();
        assertEquals("closed", alert.getStatus());
        verify(api, times(1)).close();
        verify(player, never()).sendMessage(any(Component.class));
        assertEquals(1, callbacks.size());
    }

    @Test
    void permissionAndOnlineStateAreRecheckedAtDelivery() {
        try (UpdateAlert alert = new UpdateAlert(plugin, api)) {
            alert.check();
            callbacks.getFirst().accept("2.0.0");
            alert.notifyIfAvailable(player);
            when(player.hasPermission("eritemclear.admin")).thenReturn(false);
            deliveries.getFirst().run();
            when(player.hasPermission("eritemclear.admin")).thenReturn(true);
            alert.notifyIfAvailable(player);
            when(player.isOnline()).thenReturn(false);
            deliveries.getLast().run();
            verify(player, never()).sendMessage(any(Component.class));
        }
    }

    @Test
    void failureClearsAvailableVersionAndAllowsRetry() {
        try (UpdateAlert alert = new UpdateAlert(plugin, api)) {
            alert.check();
            callbacks.getLast().accept("2.0.0");
            alert.check();
            callbacks.getLast().accept("error");
            assertEquals("error", alert.getStatus());
            alert.notifyIfAvailable(player);
            assertTrue(deliveries.isEmpty());
            alert.check();
            callbacks.getLast().accept("2.1.0");
            assertEquals("available: 2.1.0", alert.getStatus());
        }
    }

    @Test
    void notificationUsesConfiguredTemplateWithLiteralVersionValues() {
        var cfg = new YamlConfiguration();
        cfg.set("messages.update-available", "CUSTOM {version} / {current}");
        plugin.getSettings().load(cfg);
        try (var alert = new UpdateAlert(plugin, api)) {
            alert.check(); callbacks.getFirst().accept("2.0.0+build&c123");
            // Invalid SemVer never reaches the template.
            verify(console).sendMessage(any(Component.class));
            alert.check(); callbacks.getLast().accept("2.1.0");
            var messages = ArgumentCaptor.forClass(Component.class);
            verify(console, times(2)).sendMessage(messages.capture());
            assertEquals("CUSTOM 2.1.0 / 1.9.9", PlainTextComponentSerializer.plainText()
                    .serialize(messages.getAllValues().getLast()).replace("[ErItemClear] ", ""));
        }
    }
}
