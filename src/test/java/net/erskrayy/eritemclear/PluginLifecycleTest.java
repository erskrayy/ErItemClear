package net.erskrayy.eritemclear;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.entity.ItemEntityMock;
import net.erskrayy.eritemclear.item.ItemTracker;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import be.seeseemelk.mockbukkit.scheduler.BukkitSchedulerMock;
import static org.junit.jupiter.api.Assertions.*;

class PluginLifecycleTest {
    private ServerMock server;
    @BeforeEach void setup() { server = MockBukkit.mock(new TestServer()); server.addSimpleWorld("world").loadChunk(0, 0); }
    @AfterEach void close() { MockBukkit.unmock(); }

    private YamlConfiguration configuration() {
        var cfg = new YamlConfiguration(); cfg.set("config-version", 2); cfg.set("holograms.enabled", false);
        cfg.set("update-check.enabled", false); cfg.set("default-time", 60); return cfg;
    }

    @Test void actualPluginReloadAndDisablePreserveDropAndDeadline() throws Exception {
        var plugin = load(configuration());
        assertTrue(plugin.isEnabled());
        var item = new ItemEntityMock(server, UUID.randomUUID(), new ItemStack(Material.STONE));
        item.teleport(new Location(server.getWorld("world"), 1, 64, 1));
        plugin.getItemTracker().track(item);
        Long deadline = item.getPersistentDataContainer().get(ItemTracker.DEADLINE_KEY, PersistentDataType.LONG);
        assertNotNull(deadline);
        long tasks = activeTasks(plugin);
        assertEquals(1, tasks);
        plugin.loadConfiguration(); plugin.loadConfiguration();
        assertEquals(tasks, activeTasks(plugin));
        var cfg = configuration(); cfg.set("default-time", -1);
        cfg.save(new java.io.File(plugin.getDataFolder(), "config.yml"));
        assertThrows(RuntimeException.class, plugin::loadConfiguration);
        assertEquals(60, plugin.getSettings().getDefaultTime());
        assertEquals(deadline.longValue(), plugin.getItemTracker().get(item.getUniqueId()).getExpiresAt());
        server.getPluginManager().disablePlugin(plugin);
        assertFalse(item.isDead()); assertEquals(0, plugin.getItemTracker().size());
        assertEquals(deadline, item.getPersistentDataContainer().get(ItemTracker.DEADLINE_KEY, PersistentDataType.LONG));
        assertEquals(0, activeTasks(plugin));
    }

    @Test void invalidFirstConfigurationDisablesPluginWithoutStartingTasks() throws Exception {
        var cfg = configuration(); cfg.set("default-time", -1);
        var plugin = load(cfg);
        assertFalse(plugin.isEnabled()); assertNull(plugin.getItemTracker());
    }

    @SuppressWarnings("unchecked") // MockBukkit's class-based loader uses a raw Class signature.
    private BetterItemClear load(YamlConfiguration config) throws Exception {
        var plugin = (BetterItemClear) server.getPluginManager().loadPlugin(BetterItemClear.class, new Object[0]);
        java.nio.file.Files.createDirectories(plugin.getDataFolder().toPath());
        config.save(new java.io.File(plugin.getDataFolder(), "config.yml"));
        server.getPluginManager().enablePlugin(plugin);
        return plugin;
    }

    private long activeTasks(Plugin plugin) {
        return ((TestServer) server).scheduler.created.stream()
                .filter(t -> t.getOwner() == plugin && server.getScheduler().isQueued(t.getTaskId())).count();
    }

    // MockBukkit 3.x getPendingTasks() is unimplemented. Retain real scheduling,
    // observing task creation at its public boundary instead.
    static final class TestServer extends ServerMock {
        final TestScheduler scheduler = new TestScheduler();
        @Override public BukkitSchedulerMock getScheduler() { return scheduler; }
    }
    static final class TestScheduler extends BukkitSchedulerMock {
        final List<BukkitTask> created = new ArrayList<>();
        @Override public synchronized BukkitTask runTaskTimer(Plugin plugin, Runnable action, long delay, long period) {
            var task = super.runTaskTimer(plugin, action, delay, period); created.add(task); return task;
        }
    }
}
