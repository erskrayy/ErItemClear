package net.erskrayy.eritemclear.task;

import net.erskrayy.eritemclear.ItemTestSupport;
import net.erskrayy.eritemclear.command.Commands;
import org.bukkit.command.Command;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SuppressWarnings("removal")
class CleanerTest extends ItemTestSupport {
    @Test
    void clearCommandFromRemovalListenerCanFinishWhileCleanerIsRunning() {
        var first = item(); track(first, 1);
        var second = item(); track(second, 1);
        var commands = new Commands(plugin);
        var cleared = new AtomicBoolean();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler public void onRemove(EntityRemoveEvent event) {
                if (event.getEntity() == first && cleared.compareAndSet(false, true)) {
                    commands.onCommand(server.getConsoleSender(), mock(Command.class), "eic", new String[]{"clear"});
                    commands.tick();
                }
            }
        }, plugin);
        clock.advance(1000);
        assertDoesNotThrow(cleaner::run);
        assertTrue(cleared.get());
        assertTrue(first.isDead()); assertTrue(second.isDead());
        assertEquals(0, tracker.size());
    }

    @Test
    void transientTextFailureMustNotAbandonTheItem() {
        var item = item(); var data = track(item, 2);
        doThrow(new IllegalStateException("temporary text failure")).doCallRealMethod()
                .when(hologram).updateText(any(), anyInt(), anyInt());
        clock.advance(1000); cleaner.run();
        assertSame(data, tracker.get(item.getUniqueId()));
        clock.advance(1000); cleaner.run();
        assertTrue(item.isDead()); assertEquals(0, tracker.size());
    }

    @Test
    void missingDisplayMustNotCancelTheItemDeadline() {
        var item = item(); var data = track(item, 1); data.getDisplay().remove();
        clock.advance(1000); cleaner.run();
        assertTrue(item.isDead()); assertEquals(0, tracker.size());
    }

    @Test
    void transientItemRemovalFailureIsRetriedAfterItsDisplayWasRemoved() {
        var item = spy(item()); var data = track(item, 1); var display = data.getDisplay();
        doThrow(new IllegalStateException("temporary removal failure")).doCallRealMethod().when(item).remove();
        clock.advance(1000); cleaner.run();
        assertSame(data, tracker.get(item.getUniqueId()));
        cleaner.run();
        assertTrue(item.isDead()); assertTrue(display.isDead()); assertEquals(0, tracker.size());
    }

    @Test
    void brokenDisplayCleanupDoesNotAbortOtherItemsAndCanRecover() {
        var broken = item(); var data = track(broken, 1); var display = data.getDisplay();
        var healthy = item(); track(healthy, 1);
        doThrow(new IllegalStateException("temporary display removal failure")).when(display).remove();
        clock.advance(1000); assertDoesNotThrow(cleaner::run);
        assertTrue(healthy.isDead()); assertTrue(broken.isDead(), "cosmetics cannot block removal");
        assertSame(data, tracker.get(broken.getUniqueId()), "retry unfinished display cleanup");
        doCallRealMethod().when(display).remove(); cleaner.run();
        assertTrue(display.isDead()); assertEquals(0, tracker.size());
    }

    @Test
    void removalListenerCanAddAnItemWithoutInvalidatingTheSweep() {
        var first = item(); track(first, 1); var second = item(); track(second, 1); var added = item();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler public void onRemove(EntityRemoveEvent event) {
                if (event.getEntity() == first) track(added, 2);
            }
        }, plugin);
        clock.advance(1000); assertDoesNotThrow(cleaner::run);
        assertTrue(first.isDead()); assertTrue(second.isDead()); assertEquals(1, tracker.size());
        cleaner.run(); assertFalse(added.isDead());
        clock.advance(2000); cleaner.run(); assertTrue(added.isDead());
    }

    @Test
    void removalListenerCanUntrackAnotherItemWithoutAbortingTheSweep() {
        var first = item(); track(first, 1); var picked = item(); track(picked, 5);
        var last = item(); track(last, 1);
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler public void onRemove(EntityRemoveEvent event) {
                if (event.getEntity() == first) tracker.unload(picked);
            }
        }, plugin);
        clock.advance(1000); assertDoesNotThrow(cleaner::run);
        assertTrue(first.isDead()); assertTrue(last.isDead()); assertFalse(picked.isDead());
        assertEquals(0, tracker.size());
    }

    @Test
    void removalListenerReplacementForTheSameIdIsNotDiscarded() {
        var item = item(); var original = track(item, 1); var oldDisplay = original.getDisplay();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler public void onRemove(EntityRemoveEvent event) {
                if (event.getEntity() == oldDisplay) {
                    tracker.unload(item);
                    track(item, 5);
                }
            }
        }, plugin);
        clock.advance(1000); cleaner.run();
        // Reentrant replacement owns its own queue token, never removed by old completion.
        var replacement = tracker.get(item.getUniqueId());
        assertNotNull(replacement);
        assertNotSame(original, replacement);
        assertEquals(clock.millis() + 5000, replacement.getExpiresAt());
        cleaner.run(); assertEquals(0, tracker.size());
    }

    @Test
    void nullDisplayMustNotCancelTheItemDeadline() {
        doReturn(null).when(hologram).create(any(), anyInt(), anyInt());
        var item = item(); track(item, 1);
        clock.advance(1000); cleaner.run();
        assertTrue(item.isDead()); assertEquals(0, tracker.size());
    }

    @Test
    void alreadyRemovedItemStillHasItsDisplayCleanedUp() {
        var item = item(); var display = track(item, 5).getDisplay(); item.remove(); cleaner.run();
        assertTrue(display.isDead()); assertEquals(0, tracker.size());
    }

    @Test
    void ordinaryCountdownAndRepeatedSweepsRemoveEachEntityOnce() {
        var item = item(); var display = track(item, 2).getDisplay();
        clock.advance(1000); cleaner.run(); assertFalse(item.isDead());
        assertEquals(1, tracker.get(item.getUniqueId()).secondsLeft(clock.millis()));
        clock.advance(1000); cleaner.run(); cleaner.run();
        assertTrue(item.isDead()); assertTrue(display.isDead()); assertEquals(0, tracker.size());
    }
}
