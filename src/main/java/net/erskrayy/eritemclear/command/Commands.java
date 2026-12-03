package net.erskrayy.eritemclear.command;

import net.erskrayy.eritemclear.BetterItemClear;
import net.erskrayy.eritemclear.config.Settings;
import net.erskrayy.eritemclear.data.TrackedItem;
import net.erskrayy.eritemclear.item.ItemTracker;
import net.erskrayy.eritemclear.service.Color;
import net.kyori.adventure.text.Component;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.*;

public final class Commands implements CommandExecutor, TabCompleter, AutoCloseable {
    private static final List<String> ACTIONS = List.of("help", "info", "status", "reload", "clear", "cancel");
    private final BetterItemClear plugin;
    private final Settings settings;
    private final ItemTracker tracker;
    private ClearOperation operation;
    private CommandSender initiator;

    public Commands(BetterItemClear plugin) {
        this.plugin = plugin; this.settings = plugin.getSettings(); this.tracker = plugin.getItemTracker();
    }

    private boolean allowed(CommandSender sender, String action) {
        return sender.hasPermission("eritemclear.admin") || sender.hasPermission("eritemclear.command." + action);
    }

    @Override public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                                       @NotNull String label, @NotNull String[] args) {
        String action = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        if (!ACTIONS.contains(action)) { send(sender, "usage"); return true; }
        if (!allowed(sender, action)) { send(sender, "no-permission"); return true; }
        if (args.length > ((action.equals("info") || action.equals("clear")) ? 2 : 1)) {
            send(sender, "usage"); return true;
        }
        String world = args.length == 2 ? args[1] : null;
        if (world != null && plugin.getServer().getWorld(world) == null) {
            send(sender, "invalid-world", "world", world); return true;
        }
        switch (action) {
            case "help" -> send(sender, "usage");
            case "info" -> info(sender, world);
            case "status" -> send(sender, "status", "version", plugin.getPluginMeta().getVersion(),
                    "entities", tracker.size(), "holograms", tracker.displayCount(), "errors", tracker.getErrorCount(),
                    "duration", String.format(Locale.ROOT, "%.3f", tracker.getLastTickNanos() / 1_000_000.0),
                    "processed", operation == null ? 0 : operation.getProcessed(),
                    "total", operation == null ? 0 : operation.getTotal(), "update", plugin.getUpdateStatus());
            case "reload" -> {
                try { plugin.loadConfiguration(); send(sender, "reload-success"); }
                catch (RuntimeException ex) { send(sender, "reload-error", "error", ex.getMessage()); }
            }
            case "clear" -> start(sender, world);
            case "cancel" -> {
                if (operation == null) send(sender, "clear-none");
                else {
                    var cancelled = operation;
                    operation.cancel(); operation = null; initiator = null;
                    send(sender, "clear-cancelled", "count", cancelled.getEntities(), "items", cancelled.getItems());
                }
            }
            default -> throw new IllegalStateException(action);
        }
        return true;
    }

    private List<TrackedItem> selected(String world) {
        return tracker.snapshot().stream().filter(data -> !data.getItem().isDead() && data.getItem().isValid())
                .filter(data -> world == null || world.equals(data.getItem().getWorld().getName())).toList();
    }

    private void info(CommandSender sender, String world) {
        var selected = selected(world);
        long total = 0;
        Map<String, long[]> materials = new TreeMap<>();
        for (var data : selected) {
            var stack = data.getItem().getItemStack();
            total += stack.getAmount();
            long[] counts = materials.computeIfAbsent(stack.getType().name(), ignored -> new long[2]);
            counts[0]++; counts[1] += stack.getAmount();
        }
        send(sender, "info-header");
        send(sender, "info-total", "total", selected.size(), "entities", selected.size(), "items", total);
        materials.forEach((material, counts) -> send(sender, "info-material", "material", material,
                "count", counts[1], "items", counts[1], "entities", counts[0]));
        send(sender, "info-footer");
    }

    private void start(CommandSender sender, String world) {
        if (operation != null) {
            send(sender, "clear-running", "processed", operation.getProcessed(), "total", operation.getTotal()); return;
        }
        operation = new ClearOperation(tracker, selected(world).stream().map(d -> d.getItem().getUniqueId()).toList());
        initiator = sender;
        send(sender, "clear-started", "total", operation.getTotal());
    }

    public void tick() {
        ClearOperation current = operation;
        if (current == null) return;
        current.step(settings.getBatchSize());
        if (operation == current && current.done()) {
            CommandSender sender = initiator;
            operation = null; initiator = null;
            if (sender != null && plugin.isEnabled() && (!(sender instanceof Player player) || player.isOnline())) {
                send(sender, "clear-success", "count", current.getEntities(), "entities", current.getEntities(),
                        "items", current.getItems(), "errors", current.getFailures());
            }
        }
    }

    public boolean isClearing() { return operation != null; }

    private void send(CommandSender sender, String key, Object... values) {
        Component text = Color.parse(settings.getPrefix() + settings.message(key));
        for (int i = 0; i < values.length; i += 2) {
            String token = "{" + values[i] + "}";
            Component value = Component.text(String.valueOf(values[i + 1]));
            text = text.replaceText(builder -> builder.matchLiteral(token).replacement(value));
        }
        sender.sendMessage(text);
    }

    @Override public @NotNull List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                                        @NotNull String alias, @NotNull String[] args) {
        if (args.length == 1) return ACTIONS.stream().filter(a -> allowed(sender, a))
                .filter(a -> a.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        if (args.length == 2 && (args[0].equalsIgnoreCase("info") || args[0].equalsIgnoreCase("clear"))
                && allowed(sender, args[0].toLowerCase(Locale.ROOT))) {
            return plugin.getServer().getWorlds().stream().map(org.bukkit.World::getName)
                    .filter(w -> w.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))).sorted().toList();
        }
        return List.of();
    }

    @Override public void close() {
        if (operation != null) operation.cancel();
        operation = null; initiator = null;
    }
}
