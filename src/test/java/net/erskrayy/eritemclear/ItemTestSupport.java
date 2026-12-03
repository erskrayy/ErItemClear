package net.erskrayy.eritemclear;

import be.seeseemelk.mockbukkit.MockBukkit;
import be.seeseemelk.mockbukkit.ServerMock;
import be.seeseemelk.mockbukkit.WorldMock;
import be.seeseemelk.mockbukkit.entity.DisplayMock;
import be.seeseemelk.mockbukkit.entity.ItemEntityMock;
import be.seeseemelk.mockbukkit.plugin.MockBukkitPluginLoader;
import net.erskrayy.eritemclear.config.Settings;
import net.erskrayy.eritemclear.data.TrackedItem;
import net.erskrayy.eritemclear.effect.Effects;
import net.erskrayy.eritemclear.item.Hologram;
import net.erskrayy.eritemclear.item.ItemTracker;
import net.erskrayy.eritemclear.task.Cleaner;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

import java.io.StringReader;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.logging.Logger;

import static org.mockito.Mockito.*;

@SuppressWarnings({"deprecation", "removal"}) // MockBukkit's loader uses the legacy Bukkit test API.
public abstract class ItemTestSupport {
    protected ServerMock server;
    protected WorldMock world;
    protected BetterItemClear plugin;
    protected Settings settings;
    protected Hologram hologram;
    protected Cleaner cleaner;
    protected ItemTracker tracker;
    protected Effects effects;
    protected MutableClock clock;

    @BeforeEach
    void setUpItems() throws Exception {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        world.loadChunk(0, 0);
        plugin = mock(BetterItemClear.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getLogger()).thenReturn(Logger.getLogger("CleanerTest"));
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getName()).thenReturn("ErItemClear");
        when(plugin.getPluginLoader()).thenReturn(new MockBukkitPluginLoader());
        when(plugin.getDescription()).thenReturn(new PluginDescriptionFile(new StringReader(
                "name: ErItemClear\nversion: 1.0\nmain: net.erskrayy.eritemclear.BetterItemClear\nauthors: [test]\n")));
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        settings = new Settings(plugin);
        settings.load();
        when(plugin.getSettings()).thenReturn(settings);
        hologram = spy(new Hologram(settings));
        doAnswer(call -> {
            TextDisplay display = display();
            display.teleport(((org.bukkit.entity.Item) call.getArgument(0)).getLocation());
            return display;
        }).when(hologram).create(any(), anyInt(), anyInt());
        effects = spy(new Effects(plugin, settings));
        clock = new MutableClock();
        tracker = new ItemTracker(plugin, settings, clock, hologram, effects);
        when(plugin.getItemTracker()).thenReturn(tracker);
        cleaner = new Cleaner(tracker);
    }

    @AfterEach
    void tearDownItems() {
        tracker.close();
        server.getScheduler().cancelTasks(plugin);
        MockBukkit.unmock();
    }

    protected ItemEntityMock item() {
        ItemEntityMock item = new ItemEntityMock(server, UUID.randomUUID(), new ItemStack(Material.STONE));
        item.teleport(new Location(world, 1, 64, 1));
        return item;
    }

    protected TextDisplay display() {
        // MockBukkit 3.x has no TextDisplay implementation. Keep its real entity
        // lifecycle (including synchronous removal events), mocking only text API.
        return mock(TestDisplay.class, withSettings()
                .useConstructor(server, UUID.randomUUID()).defaultAnswer(CALLS_REAL_METHODS));
    }

    protected TrackedItem track(ItemEntityMock item, int seconds) {
        item.getPersistentDataContainer().set(ItemTracker.DEADLINE_KEY,
                org.bukkit.persistence.PersistentDataType.LONG, clock.millis() + seconds * 1000L);
        tracker.track(item);
        return tracker.get(item.getUniqueId());
    }

    public static final class MutableClock extends Clock {
        private long now = 1_000_000L;
        public void advance(long millis) { now += millis; }
        @Override public long millis() { return now; }
        @Override public Instant instant() { return Instant.ofEpochMilli(now); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
    }

    public abstract static class TestDisplay extends DisplayMock implements TextDisplay {
        public TestDisplay(ServerMock server, UUID uuid) {
            super(server, uuid);
        }

        @Override
        public EntityType getType() {
            return EntityType.TEXT_DISPLAY;
        }
    }
}
