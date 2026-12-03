package net.erskrayy.eritemclear;

import be.seeseemelk.mockbukkit.entity.ItemEntityMock;
import net.erskrayy.eritemclear.data.TrackedItem;
import net.erskrayy.eritemclear.item.Filter;
import net.erskrayy.eritemclear.item.Lifetime;
import net.erskrayy.eritemclear.listener.ItemEvents;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.entity.ItemMergeEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.Bukkit;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

// These assertions intentionally expose separate, unfixed lifecycle defects.
class HypothesisProbeTest extends ItemTestSupport {
    private MockedStatic<Bukkit> bukkit;
    private final List<Runnable> nextTick = new ArrayList<>();

    @BeforeEach
    void setUpScheduler() {
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        doAnswer(invocation -> {
            nextTick.add(invocation.getArgument(1));
            return null;
        }).when(scheduler).runTask(eq(plugin), any(Runnable.class));
        bukkit = mockStatic(Bukkit.class, CALLS_REAL_METHODS);
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
    }

    @AfterEach
    void closeScheduler() {
        bukkit.close();
    }

    private void tick() {
        List<Runnable> tasks = List.copyOf(nextTick);
        nextTick.clear();
        tasks.forEach(Runnable::run);
    }

    private ItemEvents events() {
        ItemEvents events = new ItemEvents(plugin, new Filter(settings), new Lifetime(settings), hologram);
        server.getPluginManager().registerEvents(events, plugin);
        return events;
    }

    @Test
    void cancelledPickupKeepsTracking() {
        events();
        ItemEntityMock item = item();
        TrackedItem data = track(item, 2);
        EntityPickupItemEvent event = new EntityPickupItemEvent(server.addPlayer(), item, 0);
        event.setCancelled(true);
        server.getPluginManager().callEvent(event);
        assertSame(data, tracked.get(item.getUniqueId()));
    }

    @Test
    void cancelledMergeKeepsTracking() {
        events();
        ItemEntityMock source = item();
        TrackedItem data = track(source, 2);
        ItemMergeEvent event = new ItemMergeEvent(source, item());
        event.setCancelled(true);
        server.getPluginManager().callEvent(event);
        assertSame(data, tracked.get(source.getUniqueId()));
    }

    @Test
    void cancelledDespawnKeepsTracking() {
        events();
        ItemEntityMock item = item();
        TrackedItem data = track(item, 2);
        ItemDespawnEvent event = new ItemDespawnEvent(item, item.getLocation());
        event.setCancelled(true);
        server.getPluginManager().callEvent(event);
        assertSame(data, tracked.get(item.getUniqueId()));
    }

    @Test
    void duplicateDeferredSpawnCreatesOnlyOneDisplay() {
        events();
        doAnswer(invocation -> {
            var display = display();
            display.teleport(((ItemEntityMock) invocation.getArgument(0)).getLocation());
            return display;
        }).when(hologram).create(any(), anyInt(), anyInt());
        ItemEntityMock item = item();
        server.getPluginManager().callEvent(new ItemSpawnEvent(item, item.getLocation()));
        server.getPluginManager().callEvent(new ItemSpawnEvent(item, item.getLocation()));
        tick();
        assertEquals(1, tracked.size());
        assertEquals(1, item.getPassengers().size());
    }

    @Test
    void deferredSpawnDoesNotResurrectRemovedItem() {
        events();
        ItemEntityMock item = item();
        server.getPluginManager().callEvent(new ItemSpawnEvent(item, item.getLocation()));
        item.remove();
        tick();
        assertTrue(tracked.isEmpty());
        assertTrue(item.getPassengers().isEmpty());
    }
}
