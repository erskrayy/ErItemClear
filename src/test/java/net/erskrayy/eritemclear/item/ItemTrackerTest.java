package net.erskrayy.eritemclear.item;

import net.erskrayy.eritemclear.ItemTestSupport;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.ItemMergeEvent;
import net.erskrayy.eritemclear.listener.ItemEvents;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.bukkit.persistence.PersistentDataType;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ItemTrackerTest extends ItemTestSupport {
    @Test void repeatedDiscoveryDoesNotExtendDeadlineOrCreateDisplay() {
        var item = item(); tracker.track(item); var data = tracker.get(item.getUniqueId());
        clock.advance(1999); tracker.track(item);
        assertSame(data, tracker.get(item.getUniqueId()));
        assertEquals(59, data.secondsLeft(clock.millis()));
        verify(hologram, times(1)).create(any(), anyInt(), anyInt());
    }

    @Test void unloadAndRestartPreserveOriginalDeadlineAndItems() {
        var item = item(); var data = track(item, 2); var display = data.getDisplay();
        tracker.unload(item); assertEquals(0, tracker.size());
        assertFalse(item.isDead()); assertTrue(display.isDead());
        clock.advance(1000); tracker.track(item);
        assertEquals(data.getExpiresAt(), tracker.get(item.getUniqueId()).getExpiresAt());
        tracker.close(); tracker.close(); assertFalse(item.isDead());
        clock.advance(1000);
        tracker = new ItemTracker(plugin, settings, clock, hologram, effects);
        tracker.track(item); tracker.tick(); assertTrue(item.isDead());
    }

    @Test void displayCreationAndEffectsFailuresCannotPreventRemoval() {
        doThrow(new IllegalStateException("display unavailable")).when(hologram).create(any(), anyInt(), anyInt());
        doThrow(new IllegalStateException("effect unavailable")).when(effects).play(any());
        var item = item(); track(item, 1);
        clock.advance(1000); tracker.tick();
        assertTrue(item.isDead()); assertEquals(0, tracker.size()); assertEquals(2, tracker.getErrorCount());
    }

    @Test void partialPickupRetainsDeadlineAndRemainingStack() {
        server.getPluginManager().registerEvents(new ItemEvents(tracker), plugin);
        var item = item(); var initial = item.getItemStack(); initial.setAmount(10); item.setItemStack(initial);
        var data = track(item, 20);
        server.getPluginManager().callEvent(new EntityPickupItemEvent(server.addPlayer(), item, 4));
        var remainder = item.getItemStack(); remainder.setAmount(4); item.setItemStack(remainder);
        tracker.tick(); assertSame(data, tracker.get(item.getUniqueId()));
        assertEquals(4, item.getItemStack().getAmount());
    }

    @Test void mergeKeepsEarliestDeadlineAndSourceRemainder() {
        var source = item(); var target = item();
        var sourceData = track(source, 2); track(target, 60);
        tracker.merge(source, target);
        var stack = target.getItemStack(); stack.setAmount(2); target.setItemStack(stack);
        tracker.tick();
        assertEquals(sourceData.getExpiresAt(), tracker.get(target.getUniqueId()).getExpiresAt());
        assertSame(sourceData, tracker.get(source.getUniqueId()));
        clock.advance(2000); tracker.tick(); assertTrue(source.isDead()); assertTrue(target.isDead());
    }

    @Test void duplicateDeferredSpawnsCoalesceAndDeadItemsAreNotResurrected() {
        var item = item(); tracker.defer(item); tracker.defer(item); tracker.tick();
        assertEquals(1, tracker.size());
        verify(hologram, times(1)).create(any(), anyInt(), anyInt());
        var removed = item(); tracker.defer(removed); removed.remove(); tracker.tick();
        assertEquals(1, tracker.size());
    }

    @Test void oneSourceMergingIntoTwoTargetsPropagatesDeadlineToBoth() {
        var source = item(); var first = item(); var second = item();
        var sourceStack = source.getItemStack(); sourceStack.setAmount(4); source.setItemStack(sourceStack);
        for (var target : java.util.List.of(first, second)) {
            var stack = target.getItemStack(); stack.setAmount(62); target.setItemStack(stack); track(target, 60);
        }
        var deadline = track(source, 2).getExpiresAt();
        tracker.merge(source, first);
        sourceStack.setAmount(2); source.setItemStack(sourceStack);
        var stack = first.getItemStack(); stack.setAmount(64); first.setItemStack(stack);
        tracker.merge(source, second);
        stack = second.getItemStack(); stack.setAmount(64); second.setItemStack(stack); source.remove();
        tracker.tick();
        assertEquals(deadline, tracker.get(first.getUniqueId()).getExpiresAt());
        assertEquals(deadline, tracker.get(second.getUniqueId()).getExpiresAt());
    }

    @Test void mergeChainWithinOneTickPreservesEarliestSourceDeadline() {
        var first = item(); var middle = item(); var last = item();
        track(first, 2); track(middle, 30); track(last, 60);
        tracker.merge(first, middle);
        var stack = middle.getItemStack(); stack.setAmount(2); middle.setItemStack(stack); first.remove();
        tracker.merge(middle, last);
        stack = last.getItemStack(); stack.setAmount(3); last.setItemStack(stack); middle.remove();
        tracker.tick();
        assertEquals(1_002_000L, tracker.get(last.getUniqueId()).getExpiresAt());
        clock.advance(2000); tracker.tick(); assertTrue(last.isDead());
    }

    @ParameterizedTest
    @ValueSource(strings = {"unload-source", "unload-target", "shutdown"})
    void successfulMergeIsPersistedBeforePendingWorkIsReleased(String boundary) {
        var source = item(); var target = item(); track(source, 2); track(target, 60);
        tracker.merge(source, target);
        var stack = target.getItemStack(); stack.setAmount(2); target.setItemStack(stack); source.remove();
        switch (boundary) {
            case "unload-source" -> tracker.unload(source);
            case "unload-target" -> tracker.unload(target);
            case "shutdown" -> tracker.close();
        }
        assertEquals(1_002_000L, target.getPersistentDataContainer().get(ItemTracker.DEADLINE_KEY, PersistentDataType.LONG));
        tracker.close(); clock.advance(3000);
        tracker = new ItemTracker(plugin, settings, clock, hologram, effects);
        tracker.track(target); tracker.tick(); assertTrue(target.isDead());
    }

    @Test void mergeWithoutActualTransferDoesNotPropagateIntoFollowingMerge() {
        var first = item(); var middle = item(); var last = item();
        track(first, 2); track(middle, 30); track(last, 60);
        tracker.merge(first, middle); // No vanilla mutation: a later listener prevented it.
        tracker.merge(middle, last);
        var stack = last.getItemStack(); stack.setAmount(2); last.setItemStack(stack); middle.remove();
        tracker.tick();
        assertEquals(1_030_000L, tracker.get(last.getUniqueId()).getExpiresAt());
        assertEquals(1_002_000L, tracker.get(first.getUniqueId()).getExpiresAt());
    }

    @Test void expiringSourceDoesNotTurnAnUnsuccessfulMergeIntoATransfer() {
        var source = item(); var target = item(); track(source, 2); track(target, 60);
        tracker.merge(source, target); // A later listener prevented vanilla's transfer.
        clock.advance(2000); tracker.tick();
        assertTrue(source.isDead());
        assertEquals(1_060_000L, tracker.get(target.getUniqueId()).getExpiresAt());
        assertFalse(target.isDead());
    }

    @Test void mergeIsPersistedDuringUnloadEvenAfterTheChunkLoadedFlagClears() {
        var source = item(); var target = spy(item()); track(source, 2); track(target, 60);
        tracker.merge(source, target);
        var stack = target.getItemStack(); stack.setAmount(2); target.setItemStack(stack); source.remove();
        var unloadingWorld = spy(world);
        doReturn(false).when(unloadingWorld).isChunkLoaded(anyInt(), anyInt());
        doReturn(unloadingWorld).when(target).getWorld();
        tracker.unload(target);
        assertEquals(1_002_000L, target.getPersistentDataContainer().get(ItemTracker.DEADLINE_KEY, PersistentDataType.LONG));
        verify(unloadingWorld, never()).getChunkAt(anyInt(), anyInt());
    }

    @Test void reloadPreservesDeadlineAppliesProtectionAndDisablesDisplays() {
        var item = item(); var data = track(item, 20); var display = data.getDisplay();
        var config = new YamlConfiguration(); config.set("default-time", 120);
        config.set("holograms.enabled", false); settings.load(config); tracker.reload();
        assertTrue(display.isDead()); assertEquals(data.getExpiresAt(), tracker.get(item.getUniqueId()).getExpiresAt());
        config.set("excluded-worlds", java.util.List.of("world")); settings.load(config); tracker.reload();
        assertEquals(0, tracker.size()); assertFalse(item.isDead());
        assertFalse(item.getPersistentDataContainer().has(ItemTracker.DEADLINE_KEY));
    }

    @Test void hologramLimitNeverLimitsDeadlines() {
        var config = new YamlConfiguration(); config.set("holograms.max-active", 1); settings.load(config);
        var first = item(); track(first, 1); var second = item(); track(second, 1);
        assertEquals(1, tracker.displayCount()); assertEquals(2, tracker.size());
        clock.advance(1000); tracker.tick(); assertTrue(first.isDead()); assertTrue(second.isDead());
    }

    @Test void boundedBatchesEventuallyReachEveryItem() {
        var config = new YamlConfiguration(); config.set("tracking.batch-size", 1); settings.load(config);
        var first = item(); track(first, 1); var second = item(); track(second, 1);
        clock.advance(1000); tracker.tick(); assertTrue(first.isDead()); assertFalse(second.isDead());
        tracker.tick(); assertTrue(second.isDead());
    }

    @Test void realEffectFailuresAreCountedAndConsoleWarningsAreThrottled() {
        var cfg = new YamlConfiguration(); cfg.set("effects.enabled", true); settings.load(cfg);
        var logger = mock(java.util.logging.Logger.class); when(plugin.getLogger()).thenReturn(logger);
        var brokenWorld = spy(world);
        doThrow(new IllegalArgumentException("particle engine failed")).when(brokenWorld)
                .spawnParticle(any(org.bukkit.Particle.class), any(org.bukkit.Location.class), eq(10));
        var first = spy(item()); doReturn(brokenWorld).when(first).getWorld(); track(first, 1);
        var second = spy(item()); doReturn(brokenWorld).when(second).getWorld(); track(second, 1);
        clock.advance(1000); tracker.tick();
        assertTrue(first.isDead()); assertTrue(second.isDead());
        assertEquals(2, tracker.getErrorCount());
        verify(logger, times(1)).warning(anyString());
    }
}
