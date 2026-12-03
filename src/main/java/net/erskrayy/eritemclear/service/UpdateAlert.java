package net.erskrayy.eritemclear.service;

import net.erskrayy.eritemclear.BetterItemClear;
import net.erskrayy.eritemclear.update.GithubApi;
import net.erskrayy.eritemclear.update.Version;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashSet;
import java.util.Set;

/** Main-thread notification service. GithubApi's dispatcher delivers results on that thread. */
public class UpdateAlert implements AutoCloseable {
    private static final String REPO = "erskrayy/ErItemClear";
    private static final String RELEASES = "https://github.com/" + REPO + "/releases";
    private final BetterItemClear plugin;
    private final GithubApi githubApi;
    private final String currentVersion;
    private final Set<Notification> pending = new HashSet<>();
    private String availableUpdate;
    private String status = "idle";
    private long generation;
    private boolean enabled = true;
    private boolean checking;
    private boolean closed;

    public UpdateAlert(BetterItemClear plugin) {
        this(plugin, new GithubApi(plugin, REPO));
    }

    public UpdateAlert(BetterItemClear plugin, GithubApi githubApi) {
        this.plugin = plugin;
        this.githubApi = githubApi;
        this.currentVersion = plugin.getPluginMeta().getVersion();
    }

    public synchronized void check() {
        if (closed || !enabled || checking) return;
        checking = true;
        status = "checking";
        long expectedGeneration = generation;
        githubApi.getLatestVersion(latest -> accept(expectedGeneration, latest));
    }

    private synchronized void accept(long expectedGeneration, String latest) {
        if (closed || !enabled || generation != expectedGeneration || !checking) return;
        checking = false;
        availableUpdate = null;
        if (latest == null || latest.equals("error")) {
            status = "error";
            return; // GithubApi already logged the single terminal HTTP/JSON error.
        }
        if (Version.isNewerStable(latest, currentVersion)) {
            availableUpdate = latest;
            status = "available: " + latest;
            plugin.getServer().getConsoleSender().sendMessage(updateMessage(latest));
        } else {
            status = "up-to-date";
            plugin.getServer().getConsoleSender().sendMessage(message("update-current", latest));
        }
    }

    public synchronized void notifyIfAvailable(Player player) {
        if (closed || !enabled || availableUpdate == null || !player.hasPermission("eritemclear.admin")) return;
        Notification notification = new Notification(generation, availableUpdate, player);
        pending.add(notification);
        try {
            notification.task = plugin.getServer().getScheduler().runTaskLater(plugin,
                    () -> deliver(notification), 40L);
        } catch (RuntimeException failure) {
            pending.remove(notification);
            plugin.getLogger().warning("Не удалось запланировать уведомление об обновлении: " + failure.getMessage());
        }
    }

    private synchronized void deliver(Notification notification) {
        if (!pending.remove(notification) || closed || !enabled || generation != notification.generation
                || !notification.version.equals(availableUpdate) || !plugin.isEnabled()) return;
        Player player = notification.player;
        if (player.isOnline() && player.hasPermission("eritemclear.admin")) {
            player.sendMessage(updateMessage(notification.version));
        }
    }

    private Component updateMessage(String latest) {
        return message("update-available", latest).clickEvent(ClickEvent.openUrl(RELEASES));
    }

    private Component message(String key, String latest) {
        var settings = plugin.getSettings();
        return Color.parse(settings.getPrefix() + settings.message(key))
                .replaceText(b -> b.matchLiteral("{version}").replacement(Component.text(latest)))
                .replaceText(b -> b.matchLiteral("{current}").replacement(Component.text(currentVersion)))
                .replaceText(b -> b.matchLiteral("{url}").replacement(Component.text(RELEASES)));
    }

    public synchronized String getStatus() {
        if (closed) return "closed";
        if (!enabled) return "disabled";
        if (checking) {
            String apiStatus = githubApi.getStatus();
            return apiStatus == null ? "checking" : apiStatus;
        }
        return status;
    }

    public synchronized void setEnabled(boolean enabled) {
        if (closed || this.enabled == enabled) return;
        this.enabled = enabled;
        invalidate();
        status = enabled ? "idle" : "disabled";
        if (!enabled) githubApi.cancel();
    }

    private void invalidate() {
        generation++;
        checking = false;
        availableUpdate = null;
        for (Notification notification : pending) {
            if (notification.task != null) notification.task.cancel();
        }
        pending.clear();
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        invalidate();
        status = "closed";
        githubApi.close();
    }

    private static final class Notification {
        final long generation;
        final String version;
        final Player player;
        BukkitTask task;
        Notification(long generation, String version, Player player) {
            this.generation = generation;
            this.version = version;
            this.player = player;
        }
    }
}
