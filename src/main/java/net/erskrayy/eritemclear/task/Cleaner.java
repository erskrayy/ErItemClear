package net.erskrayy.eritemclear.task;

import net.erskrayy.eritemclear.BetterItemClear;
import net.erskrayy.eritemclear.data.TrackedItem;
import net.erskrayy.eritemclear.effect.Effects;
import net.erskrayy.eritemclear.item.Hologram;
import org.bukkit.Location;
import org.bukkit.entity.Item;
import org.bukkit.entity.TextDisplay;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public class Cleaner extends BukkitRunnable {

    private final BetterItemClear plugin;
    private final Hologram hologram;
    private final Effects effects;

    public Cleaner(BetterItemClear plugin, Hologram hologram, Effects effects) {
        this.plugin = plugin;
        this.hologram = hologram;
        this.effects = effects;
    }

    @Override
    public void run() {
        Map<UUID, TrackedItem> active = plugin.getActiveHolograms();

        // Entity removal fires synchronous events that may change the live map.
        // Copy entries as well as keys so callbacks cannot replace snapshot values.
        for (Map.Entry<UUID, TrackedItem> entry : new LinkedHashMap<>(active).entrySet()) {
            UUID itemId = entry.getKey();
            TrackedItem data = entry.getValue();
            if (active.get(itemId) != data) continue;

            try {
                if (processItem(data)) {
                    active.remove(itemId, data);
                }
            } catch (Exception ex) {
                plugin.getLogger().warning("[Cleaner] Ошибка при обработке предмета " + itemId + ": " + ex);
                // Keep unfinished cleanup for the next sweep. Recovery must not
                // call the same failing entity API or abandon a live item.
            }
        }
    }

    private boolean processItem(TrackedItem data) {
        TextDisplay display = data.getDisplay();
        Item item = data.getItem();

        if (item == null || item.isDead()) {
            hologram.remove(display);
            return true;
        }

        Location loc = item.getLocation();
        boolean isChunkLoaded = loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4);

        if (data.getTimeLeft() > 0) {
            data.decrementTime();
        }

        if (data.getTimeLeft() <= 0) {
            if (isChunkLoaded) {
                effects.play(item);
            }
            hologram.remove(display);
            item.remove();
            return true;
        } else if (isChunkLoaded && display != null && !display.isDead()) {
            int amount = item.getItemStack().getAmount();
            hologram.updateText(display, data.getTimeLeft(), amount);
        }
        return false;
    }
}
