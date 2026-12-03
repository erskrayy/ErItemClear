package net.erskrayy.eritemclear.item;

import net.erskrayy.eritemclear.config.Settings;
import net.erskrayy.eritemclear.data.TrackedItem;
import net.erskrayy.eritemclear.effect.Effects;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Item;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.time.Clock;
import java.util.*;

/** Owns loaded items. All methods must run on the server thread. */
public final class ItemTracker implements AutoCloseable {
    public static final NamespacedKey DEADLINE_KEY = NamespacedKey.fromString("eritemclear:expires_at");
    private final JavaPlugin plugin;
    private final Settings settings;
    private final Clock clock;
    private final Hologram hologram;
    private final Effects effects;
    private final Filter filter;
    private final Lifetime lifetime;
    private final Map<UUID, TrackedItem> items = new LinkedHashMap<>();
    // Queue tokens hold no entities, so unloading immediately releases world references.
    private final Deque<Token> rotation = new ArrayDeque<>();
    private final Map<UUID, Item> pending = new LinkedHashMap<>();
    private final Map<MergeKey, Merge> merges = new LinkedHashMap<>();
    private final Map<UUID, Set<MergeKey>> mergeLinks = new HashMap<>();
    private long generation;
    private int displays;
    private long errors;
    private long lastWarning = Long.MIN_VALUE;
    private long lastTickNanos;
    private boolean closed;

    public ItemTracker(JavaPlugin plugin, Settings settings, Clock clock) {
        this(plugin, settings, clock, new Hologram(settings), new Effects(plugin, settings));
    }

    public ItemTracker(JavaPlugin plugin, Settings settings, Clock clock, Hologram hologram, Effects effects) {
        this.plugin = plugin;
        this.settings = settings;
        this.clock = clock;
        this.hologram = hologram;
        this.effects = effects;
        this.filter = new Filter(settings);
        this.lifetime = new Lifetime(settings);
    }

    public void track(Item item) {
        if (closed) return;
        try {
            UUID id = item.getUniqueId();
            if (item.isDead() || !item.isValid()) { forget(id, items.get(id)); return; }
            if (!loaded(item)) { unload(item); return; }
            if (filter.isExcluded(item)) { protect(item); return; }
            TrackedItem current = items.get(id);
            if (current != null) return;
            long now = clock.millis();
            Long persisted = item.getPersistentDataContainer().get(DEADLINE_KEY, PersistentDataType.LONG);
            long deadline = persisted != null ? persisted
                    : now + lifetime.calculate(item.getItemStack().getType().name(), item.getWorld().getName()) * 1000L;
            item.getPersistentDataContainer().set(DEADLINE_KEY, PersistentDataType.LONG, deadline);
            TrackedItem data = new TrackedItem(item, deadline, ++generation);
            items.put(id, data);
            rotation.addLast(new Token(id, data.getGeneration()));
            if (deadline > now) render(data, now);
        } catch (Exception ex) { failed("обнаружение предмета", ex); }
    }

    public void reconcile(Item item) { track(item); }

    public void defer(Item item) {
        if (!closed) pending.put(item.getUniqueId(), item);
    }

    public void merge(Item source, Item target) {
        if (closed) return;
        // Previous transfers involving either entity have already happened by
        // the time vanilla starts another merge. Persist them before capturing
        // this edge, including A -> B -> C chains within the same server tick.
        settleRelatedMerges(source.getUniqueId(), true);
        settleRelatedMerges(target.getUniqueId(), true);
        // Deadlines are captured before vanilla mutates/removes the source.
        long earliest = Math.min(deadline(source), deadline(target));
        MergeKey key = new MergeKey(source.getUniqueId(), target.getUniqueId());
        enqueueMerge(key, new Merge(source, target, source.getItemStack().getAmount(),
                target.getItemStack().getAmount(), earliest));
    }

    private void enqueueMerge(MergeKey key, Merge merge) {
        merges.put(key, merge);
        mergeLinks.computeIfAbsent(key.source, ignored -> new LinkedHashSet<>()).add(key);
        mergeLinks.computeIfAbsent(key.target, ignored -> new LinkedHashSet<>()).add(key);
    }

    private void settleRelatedMerges(UUID id, boolean retry) {
        Set<MergeKey> related = mergeLinks.get(id);
        if (related == null) return;
        for (MergeKey key : List.copyOf(related)) settleMerge(key, retry);
    }

    private void unlinkMerge(UUID id, MergeKey key) {
        Set<MergeKey> related = mergeLinks.get(id);
        if (related != null) {
            related.remove(key);
            if (related.isEmpty()) mergeLinks.remove(id);
        }
    }

    private void settleMerge(MergeKey key, boolean retry) {
        Merge merge = merges.remove(key);
        if (merge == null) return;
        unlinkMerge(key.source, key); unlinkMerge(key.target, key);
        try {
            Item source = merge.source;
            Item target = merge.target;
            if (!target.isDead() && target.isValid()
                    && (source.isDead() || source.getItemStack().getAmount() < merge.sourceAmount
                    || target.getItemStack().getAmount() > merge.targetAmount)) {
                if (filter.isExcluded(target)) protect(target);
                else {
                    long deadline = Math.min(merge.deadline, deadline(target));
                    // The unload event still exposes PDC even when the chunk's
                    // loaded flag is already false. Do not load or render it.
                    target.getPersistentDataContainer().set(DEADLINE_KEY, PersistentDataType.LONG, deadline);
                    TrackedItem data = items.get(target.getUniqueId());
                    if (data != null) data.shortenDeadline(deadline);
                }
            }
            defer(source); defer(target);
        } catch (Exception ex) {
            failed("объединение предметов", ex);
            if (retry && !closed) enqueueMerge(key, merge);
        }
    }

    private long deadline(Item item) {
        TrackedItem data = items.get(item.getUniqueId());
        if (data != null) return data.getExpiresAt();
        Long persisted = item.getPersistentDataContainer().get(DEADLINE_KEY, PersistentDataType.LONG);
        return persisted != null ? persisted : clock.millis()
                + lifetime.calculate(item.getItemStack().getType().name(), item.getWorld().getName()) * 1000L;
    }

    public void tick() {
        if (closed) return;
        long started = System.nanoTime();
        int budget = settings.getBatchSize();
        // Capture this tick's work before callbacks can enqueue further entities.
        int count = Math.min(budget, rotation.size());
        List<MergeKey> mergeBatch = new ArrayList<>(Math.min(budget, merges.size()));
        for (MergeKey key : merges.keySet()) {
            if (mergeBatch.size() == budget) break;
            mergeBatch.add(key);
        }
        // Confirm vanilla transfers before our own expiry removals can change
        // the evidence used to distinguish success from a prevented merge.
        for (MergeKey key : mergeBatch) settleMerge(key, true);
        for (int i = 0; i < count; i++) {
            Token token = rotation.pollFirst();
            if (token == null) break;
            TrackedItem data = items.get(token.id);
            if (data == null || data.getGeneration() != token.generation) continue;
            try { process(data); } catch (Exception ex) { failed("очистка предмета", ex); }
            if (items.get(token.id) == data) rotation.addLast(token);
        }
        for (Item item : take(pending, budget)) track(item);
        lastTickNanos = System.nanoTime() - started;
    }

    private static <K, T> List<T> take(Map<K, T> queue, int limit) {
        List<T> batch = new ArrayList<>(Math.min(limit, queue.size()));
        Iterator<T> iterator = queue.values().iterator();
        while (iterator.hasNext() && batch.size() < limit) { batch.add(iterator.next()); iterator.remove(); }
        return batch;
    }

    private void process(TrackedItem data) {
        Item item = data.getItem();
        if (item.isDead() || !item.isValid()) { forget(item.getUniqueId(), data); return; }
        if (!loaded(item)) { unload(item); return; }
        if (filter.isExcluded(item)) { protect(item); return; }
        if (data.getExpiresAt() <= clock.millis()) remove(data, true);
        else render(data, clock.millis());
    }

    /** Removes the current tracked entity; cosmetic failures remain queued for retry. */
    public Removal remove(UUID id) {
        TrackedItem data = items.get(id);
        if (data == null) return Removal.NONE;
        try {
            Item item = data.getItem();
            if (item.isDead() || !item.isValid()) { forget(id, data); return Removal.NONE; }
            if (!loaded(item)) { unload(item); return Removal.NONE; }
            if (filter.isExcluded(item)) { protect(item); return Removal.NONE; }
            return remove(data, false);
        } catch (Exception ex) { failed("ручная очистка", ex); return Removal.FAILED; }
    }

    private Removal remove(TrackedItem data, boolean automatic) {
        Item item = data.getItem();
        settleRelatedMerges(item.getUniqueId(), true);
        int amount = item.getItemStack().getAmount();
        if (automatic && !data.effectsPlayed()) {
            data.markEffectsPlayed();
            try { effects.play(item); } catch (Exception ex) { failed("эффекты", ex); }
        }
        boolean displayRemoved = removeDisplay(data);
        // Synchronous removal listeners may replace/untrack other entries.
        item.remove();
        if (!item.isDead() && item.isValid()) return Removal.FAILED;
        if (displayRemoved) items.remove(item.getUniqueId(), data);
        return new Removal(1, amount, 0);
    }

    private void render(TrackedItem data, long now) {
        try {
            if (!settings.getHologramsEnabled()) { removeDisplay(data); return; }
            var display = data.getDisplay();
            if (display != null && display.isDead()) {
                data.setDisplay(null); displays--; display = null;
            }
            int seconds = data.secondsLeft(now);
            int amount = data.getItem().getItemStack().getAmount();
            if (display == null) {
                if (displays >= settings.getMaxHolograms() || now < data.getNextDisplayAttempt()) return;
                data.setNextDisplayAttempt(now + 1000);
                display = hologram.create(data.getItem(), seconds, amount);
                if (display == null) return;
                data.setDisplay(display); displays++;
                if (!data.getItem().addPassenger(display)) {
                    removeDisplay(data); return;
                }
                data.textUpdated(seconds, amount);
            } else if (data.textChanged(seconds, amount)) {
                hologram.updateText(display, seconds, amount);
                data.textUpdated(seconds, amount);
            }
        } catch (Exception ex) { failed("голограмма", ex); }
    }

    private boolean removeDisplay(TrackedItem data) {
        if (data == null || data.getDisplay() == null) return true;
        var original = data.getDisplay();
        try {
            hologram.remove(original);
            if (data.getDisplay() == original) { data.setDisplay(null); displays--; }
            return true;
        } catch (Exception ex) { failed("удаление голограммы", ex); return false; }
    }

    private void forget(UUID id, TrackedItem data) {
        if (data != null && removeDisplay(data)) items.remove(id, data);
    }

    private void protect(Item item) {
        item.getPersistentDataContainer().remove(DEADLINE_KEY);
        forget(item.getUniqueId(), items.get(item.getUniqueId()));
    }

    public void unload(Item item) {
        UUID id = item.getUniqueId();
        settleRelatedMerges(id, false);
        TrackedItem data = items.remove(id);
        removeDisplay(data);
        // Do not retain an unloading entity even if cosmetic cleanup fails.
        if (data != null && data.getDisplay() != null) { data.setDisplay(null); displays--; }
        pending.remove(id);
    }

    public void reload() {
        for (TrackedItem data : snapshot()) {
            if (items.get(data.getItem().getUniqueId()) != data) continue;
            try {
                if (filter.isExcluded(data.getItem())) protect(data.getItem());
                else {
                    data.invalidateText();
                    if (displays > settings.getMaxHolograms()) removeDisplay(data);
                    else render(data, clock.millis());
                }
            } catch (Exception ex) { failed("применение настроек", ex); }
        }
    }

    private boolean loaded(Item item) {
        var location = item.getLocation();
        return item.getWorld().isChunkLoaded(location.getBlockX() >> 4, location.getBlockZ() >> 4);
    }

    private void failed(String operation, Exception ex) {
        errors++;
        long now = clock.millis();
        if (lastWarning == Long.MIN_VALUE || now - lastWarning >= 30_000) {
            lastWarning = now;
            plugin.getLogger().warning("ErItemClear: " + operation + ": " + ex + " (повторы ограничены 30 сек)");
        }
    }

    public List<TrackedItem> snapshot() { return List.copyOf(items.values()); }
    public TrackedItem get(UUID id) { return items.get(id); }
    public int size() { return items.size(); }
    public int displayCount() { return displays; }
    public long getErrorCount() { return errors; }
    public long getLastTickNanos() { return lastTickNanos; }

    @Override public void close() {
        if (closed) return;
        closed = true;
        for (MergeKey key : List.copyOf(merges.keySet())) settleMerge(key, false);
        for (TrackedItem data : snapshot()) removeDisplay(data);
        items.clear(); rotation.clear(); pending.clear(); merges.clear(); mergeLinks.clear(); displays = 0;
    }

    public record Removal(int entities, int items, int failures) {
        public static final Removal NONE = new Removal(0, 0, 0);
        public static final Removal FAILED = new Removal(0, 0, 1);
    }
    private record Token(UUID id, long generation) {}
    private record MergeKey(UUID source, UUID target) {}
    private record Merge(Item source, Item target, int sourceAmount, int targetAmount, long deadline) {}
}
