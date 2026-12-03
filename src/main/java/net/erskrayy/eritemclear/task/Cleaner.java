package net.erskrayy.eritemclear.task;

import net.erskrayy.eritemclear.item.ItemTracker;
import org.bukkit.scheduler.BukkitRunnable;

public final class Cleaner extends BukkitRunnable {
    private final ItemTracker tracker;
    public Cleaner(ItemTracker tracker) { this.tracker = tracker; }
    @Override public void run() { tracker.tick(); }
}
