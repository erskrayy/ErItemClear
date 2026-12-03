package net.erskrayy.eritemclear.command;

import net.erskrayy.eritemclear.item.ItemTracker;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.UUID;

/** A fixed set of IDs; newly dropped items are left for their normal timers. */
public final class ClearOperation {
    private final ItemTracker tracker;
    private final Deque<UUID> remaining;
    private final int total;
    private int processed;
    private int entities;
    private long items;
    private int failures;
    private boolean cancelled;

    public ClearOperation(ItemTracker tracker, Collection<UUID> ids) {
        this.tracker = tracker;
        this.remaining = new ArrayDeque<>(ids);
        total = ids.size();
    }

    public void step(int budget) {
        for (int i = 0; i < budget && !cancelled && !remaining.isEmpty(); i++) {
            var result = tracker.remove(remaining.removeFirst());
            processed++;
            entities += result.entities(); items += result.items(); failures += result.failures();
        }
    }
    public void cancel() { cancelled = true; remaining.clear(); }
    public boolean done() { return cancelled || remaining.isEmpty(); }
    public int getTotal() { return total; }
    public int getProcessed() { return processed; }
    public int getEntities() { return entities; }
    public long getItems() { return items; }
    public int getFailures() { return failures; }
}
