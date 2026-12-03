package net.erskrayy.eritemclear.task;

import net.erskrayy.eritemclear.ItemTestSupport;
import org.bukkit.entity.Entity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LoadedChunkScannerTest extends ItemTestSupport {
    @Test void scanningOnlyLoadedChunksRestoresExistingDrops() {
        var item = item();
        var chunk = spy(world.getChunkAt(0, 0));
        doReturn(new Entity[]{item}).when(chunk).getEntities();
        var scanWorld = spy(world);
        doReturn(new org.bukkit.Chunk[]{chunk}).when(scanWorld).getLoadedChunks();
        doReturn(chunk).when(scanWorld).getChunkAt(0, 0);
        var scanner = new LoadedChunkScanner(tracker, settings);
        scanner.restart(java.util.List.of(scanWorld)); scanner.tick(); tracker.tick();
        assertNotNull(tracker.get(item.getUniqueId()));
        verify(scanWorld).getChunkAt(0, 0);
    }

    @Test void chunkUnloadedAfterSnapshotIsNeverLoadedByScanner() {
        var scanWorld = spy(world); var chunk = world.getChunkAt(0, 0);
        doReturn(new org.bukkit.Chunk[]{chunk}).when(scanWorld).getLoadedChunks();
        doReturn(false).when(scanWorld).isChunkLoaded(0, 0);
        var scanner = new LoadedChunkScanner(tracker, settings);
        scanner.restart(java.util.List.of(scanWorld)); scanner.tick();
        verify(scanWorld, never()).getChunkAt(anyInt(), anyInt());
        assertEquals(0, scanner.remaining());
    }
}
