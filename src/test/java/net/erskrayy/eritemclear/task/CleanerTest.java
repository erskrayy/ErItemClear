package net.erskrayy.eritemclear.task;

import be.seeseemelk.mockbukkit.entity.ItemEntityMock;
import net.erskrayy.eritemclear.ItemTestSupport;
import net.erskrayy.eritemclear.command.Commands;
import net.erskrayy.eritemclear.data.TrackedItem;
import org.bukkit.command.Command;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SuppressWarnings("removal") // Exercise the removal event emitted by the 1.21.1 test server.
class CleanerTest extends ItemTestSupport {
    @Test
    void clearCommandFromRemovalListenerCanFinishWhileCleanerIsRunning() {
        ItemEntityMock first = item();
        track(first, 1);
        ItemEntityMock second = item();
        track(second, 1);
        // Also exercise the exact collection used by the plugin in production.
        tracked = new HashMap<>(tracked);
        when(plugin.getActiveHolograms()).thenReturn(tracked);
        Commands commands = new Commands(plugin, hologram);
        AtomicBoolean cleared = new AtomicBoolean();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onRemove(EntityRemoveEvent event) {
                if (event.getEntity() == first && cleared.compareAndSet(false, true)) {
                    commands.onCommand(server.getConsoleSender(), mock(Command.class),
                            "eic", new String[]{"clear"});
                }
            }
        }, plugin);

        assertDoesNotThrow(cleaner::run);

        assertTrue(cleared.get());
        assertTrue(first.isDead());
        assertTrue(second.isDead());
        assertTrue(tracked.isEmpty());
        assertDoesNotThrow(cleaner::run);
    }

    @Test
    void transientTextFailureMustNotAbandonTheItem() {
        ItemEntityMock item = item();
        TrackedItem data = track(item, 2);
        doThrow(new IllegalStateException("temporary text failure"))
                .doCallRealMethod().when(hologram).updateText(any(), anyInt(), anyInt());

        assertDoesNotThrow(cleaner::run);
        assertSame(data, tracked.get(item.getUniqueId()), "live item must remain eligible for cleanup");
        cleaner.run();

        assertTrue(item.isDead(), "the original deadline must still remove the item");
        assertTrue(tracked.isEmpty());
    }

    @Test
    void missingDisplayMustNotCancelTheItemDeadline() {
        ItemEntityMock item = item();
        TrackedItem data = track(item, 1);
        data.getDisplay().remove();

        cleaner.run();

        assertTrue(item.isDead(), "losing a cosmetic entity must not disable item cleanup");
        assertTrue(tracked.isEmpty());
    }

    @Test
    void transientItemRemovalFailureIsRetriedAfterItsDisplayWasRemoved() {
        ItemEntityMock item = spy(item());
        TrackedItem data = track(item, 1);
        doThrow(new IllegalStateException("temporary removal failure"))
                .doCallRealMethod().when(item).remove();

        assertDoesNotThrow(cleaner::run);
        assertSame(data, tracked.get(item.getUniqueId()), "failed removal must remain pending");
        cleaner.run();

        assertTrue(item.isDead());
        assertTrue(data.getDisplay().isDead());
        assertTrue(tracked.isEmpty());
    }

    @Test
    void brokenDisplayCleanupDoesNotAbortOtherItemsAndCanRecover() {
        ItemEntityMock broken = item();
        TrackedItem data = track(broken, 1);
        ItemEntityMock healthy = item();
        track(healthy, 1);
        doThrow(new IllegalStateException("temporary display removal failure"))
                .when(data.getDisplay()).remove();

        assertDoesNotThrow(cleaner::run, "one failing entity must not abort the whole sweep");
        assertTrue(healthy.isDead(), "unrelated expired items must be processed");
        assertTrue(tracked.containsKey(broken.getUniqueId()), "unfinished cleanup must be retried");

        doCallRealMethod().when(data.getDisplay()).remove();
        cleaner.run();
        assertTrue(broken.isDead());
        assertTrue(data.getDisplay().isDead());
        assertTrue(tracked.isEmpty());
    }

    @Test
    void removalListenerCanAddAnItemWithoutInvalidatingTheSweep() {
        ItemEntityMock first = item();
        track(first, 1);
        ItemEntityMock second = item();
        track(second, 1);
        ItemEntityMock addedByListener = item();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onRemove(EntityRemoveEvent event) {
                if (event.getEntity() == first) {
                    track(addedByListener, 2);
                }
            }
        }, plugin);

        assertDoesNotThrow(cleaner::run);

        assertTrue(first.isDead());
        assertTrue(second.isDead());
        assertEquals(1, tracked.size());
        assertEquals(2, tracked.get(addedByListener.getUniqueId()).getTimeLeft(),
                "items added during callbacks start on the following sweep");
        cleaner.run();
        assertFalse(addedByListener.isDead());
        cleaner.run();
        assertTrue(addedByListener.isDead());
        assertTrue(tracked.isEmpty());
    }

    @Test
    void removalListenerCanUntrackAnotherItemWithoutAbortingTheSweep() {
        ItemEntityMock first = item();
        track(first, 1);
        ItemEntityMock pickedUp = item();
        TrackedItem pickedUpData = track(pickedUp, 5);
        ItemEntityMock last = item();
        track(last, 1);
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onRemove(EntityRemoveEvent event) {
                if (event.getEntity() == first) {
                    tracked.remove(pickedUp.getUniqueId());
                    pickedUpData.getDisplay().remove();
                }
            }
        }, plugin);

        assertDoesNotThrow(cleaner::run);

        assertTrue(first.isDead());
        assertTrue(last.isDead());
        assertFalse(pickedUp.isDead(), "an entry released by a callback is no longer ours to process");
        assertTrue(tracked.isEmpty());
    }

    @Test
    void removalListenerReplacementForTheSameIdIsNotDiscarded() {
        ItemEntityMock item = item();
        TrackedItem original = track(item, 1);
        TrackedItem replacement = new TrackedItem(display(), item, 5, item.getLocation().getChunk());
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onRemove(EntityRemoveEvent event) {
                if (event.getEntity() == original.getDisplay()) {
                    tracked.put(item.getUniqueId(), replacement);
                }
            }
        }, plugin);

        cleaner.run();

        assertTrue(item.isDead());
        assertSame(replacement, tracked.get(item.getUniqueId()), "completion belongs only to the old entry");
        assertEquals(5, replacement.getTimeLeft());
        cleaner.run();
        assertTrue(replacement.getDisplay().isDead());
        assertTrue(tracked.isEmpty());
    }

    @Test
    void nullDisplayMustNotCancelTheItemDeadline() {
        ItemEntityMock item = item();
        tracked.put(item.getUniqueId(), new TrackedItem(null, item, 1, item.getLocation().getChunk()));

        cleaner.run();

        assertTrue(item.isDead());
        assertTrue(tracked.isEmpty());
    }

    @Test
    void alreadyRemovedItemStillHasItsDisplayCleanedUp() {
        ItemEntityMock item = item();
        TrackedItem data = track(item, 5);
        item.remove();

        cleaner.run();

        assertTrue(data.getDisplay().isDead());
        assertTrue(tracked.isEmpty());
    }

    @Test
    void ordinaryCountdownAndRepeatedSweepsRemoveEachEntityOnce() {
        ItemEntityMock item = item();
        TrackedItem data = track(item, 2);

        cleaner.run();
        assertFalse(item.isDead());
        assertEquals(1, data.getTimeLeft());
        cleaner.run();
        cleaner.run();

        assertTrue(item.isDead());
        assertTrue(data.getDisplay().isDead());
        assertTrue(tracked.isEmpty());
    }
}
