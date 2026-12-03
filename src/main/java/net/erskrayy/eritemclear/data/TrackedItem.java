package net.erskrayy.eritemclear.data;

import org.bukkit.entity.Item;
import org.bukkit.entity.TextDisplay;

/** A loaded entity and its durable deadline; never retains a Chunk. */
public final class TrackedItem {
    private final Item item;
    private final long generation;
    private long expiresAt;
    private TextDisplay display;
    private int displayedSeconds = -1;
    private int displayedAmount = -1;
    private long nextDisplayAttempt;
    private boolean effectsPlayed;

    public TrackedItem(Item item, long expiresAt, long generation) {
        this.item = item;
        this.expiresAt = expiresAt;
        this.generation = generation;
    }

    public Item getItem() { return item; }
    public TextDisplay getDisplay() { return display; }
    public long getExpiresAt() { return expiresAt; }
    public long getGeneration() { return generation; }
    public void shortenDeadline(long deadline) { expiresAt = Math.min(expiresAt, deadline); }
    public int secondsLeft(long now) {
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0, (expiresAt - now + 999) / 1000));
    }
    public void setDisplay(TextDisplay display) { this.display = display; invalidateText(); }
    public void invalidateText() { displayedSeconds = -1; displayedAmount = -1; }
    public boolean textChanged(int seconds, int amount) {
        return seconds != displayedSeconds || amount != displayedAmount;
    }
    public void textUpdated(int seconds, int amount) { displayedSeconds = seconds; displayedAmount = amount; }
    public long getNextDisplayAttempt() { return nextDisplayAttempt; }
    public void setNextDisplayAttempt(long time) { nextDisplayAttempt = time; }
    public boolean effectsPlayed() { return effectsPlayed; }
    public void markEffectsPlayed() { effectsPlayed = true; }
}
