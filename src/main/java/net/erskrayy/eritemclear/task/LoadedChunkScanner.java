package net.erskrayy.eritemclear.task;

import net.erskrayy.eritemclear.config.Settings;
import net.erskrayy.eritemclear.item.Hologram;
import net.erskrayy.eritemclear.item.ItemTracker;
import org.bukkit.World;
import org.bukkit.entity.Item;
import org.bukkit.entity.TextDisplay;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;

/** Captures coordinates, then checks loading again before accessing entities. */
public final class LoadedChunkScanner implements AutoCloseable {
    private final ItemTracker tracker;
    private final Settings settings;
    private final Deque<Position> chunks = new ArrayDeque<>();

    public LoadedChunkScanner(ItemTracker tracker, Settings settings) { this.tracker = tracker; this.settings = settings; }

    public void restart(Collection<World> worlds) {
        chunks.clear();
        for (World world : worlds) for (var chunk : world.getLoadedChunks())
            chunks.add(new Position(world, chunk.getX(), chunk.getZ()));
    }

    public void tick() {
        int count = Math.min(settings.getScanChunksPerTick(), chunks.size());
        for (int i = 0; i < count; i++) {
            Position position = chunks.removeFirst();
            if (!position.world.isChunkLoaded(position.x, position.z)) continue;
            for (var entity : position.world.getChunkAt(position.x, position.z).getEntities()) {
                if (entity instanceof Item item) tracker.defer(item);
                else if (entity instanceof TextDisplay && entity.getPersistentDataContainer().has(Hologram.OWNER_KEY)
                        && entity.getVehicle() == null) entity.remove();
            }
        }
    }
    public int remaining() { return chunks.size(); }
    @Override public void close() { chunks.clear(); }
    private record Position(World world, int x, int z) {}
}
