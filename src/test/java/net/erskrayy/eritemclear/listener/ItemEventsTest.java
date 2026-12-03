package net.erskrayy.eritemclear.listener;

import net.erskrayy.eritemclear.ItemTestSupport;
import net.erskrayy.eritemclear.item.Filter;
import net.erskrayy.eritemclear.item.Lifetime;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.entity.ItemMergeEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ItemEventsTest extends ItemTestSupport {
    @BeforeEach
    void registerEvents() {
        server.getPluginManager().registerEvents(new ItemEvents(tracker), plugin);
    }

    @Test
    void cancelledPickupKeepsDeadlineAndDisplay() {
        var item = item();
        var data = track(item, 60);
        var event = new EntityPickupItemEvent(server.addPlayer(), item, 0);
        event.setCancelled(true);
        server.getPluginManager().callEvent(event);
        tracker.tick();
        assertSame(data, tracker.get(item.getUniqueId()));
        assertFalse(data.getDisplay().isDead());
    }

    @Test
    void cancelledDespawnKeepsDeadlineAndDisplay() {
        var item = item();
        var data = track(item, 60);
        var event = new ItemDespawnEvent(item, item.getLocation());
        event.setCancelled(true);
        server.getPluginManager().callEvent(event);
        tracker.tick();
        assertSame(data, tracker.get(item.getUniqueId()));
        assertFalse(data.getDisplay().isDead());
    }

    @Test
    void cancelledMergeKeepsBothItems() {
        var source = item();
        var target = item();
        var data = track(source, 60);
        track(target, 60);
        var event = new ItemMergeEvent(source, target);
        event.setCancelled(true);
        server.getPluginManager().callEvent(event);
        tracker.tick();
        assertSame(data, tracker.get(source.getUniqueId()));
        assertEquals(2, tracker.size());
    }
}
