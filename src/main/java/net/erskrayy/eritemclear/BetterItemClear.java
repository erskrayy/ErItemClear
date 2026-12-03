package net.erskrayy.eritemclear;

import net.erskrayy.eritemclear.command.Commands;
import net.erskrayy.eritemclear.config.Settings;
import net.erskrayy.eritemclear.item.ItemTracker;
import net.erskrayy.eritemclear.listener.ItemEvents;
import net.erskrayy.eritemclear.service.Banner;
import net.erskrayy.eritemclear.service.UpdateAlert;
import net.erskrayy.eritemclear.task.LoadedChunkScanner;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.time.Clock;
import java.util.Objects;

public class BetterItemClear extends JavaPlugin implements Listener {
    private Settings settings;
    private ItemTracker tracker;
    private Commands commands;
    private LoadedChunkScanner scanner;
    private UpdateAlert updateAlert;
    private BukkitTask task;

    @Override public void onEnable() {
        saveDefaultConfig();
        settings = new Settings(this);
        try { settings.load(); }
        catch (RuntimeException ex) {
            getLogger().severe("Не удалось загрузить config.yml: " + ex.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        tracker = new ItemTracker(this, settings, Clock.systemUTC());
        scanner = new LoadedChunkScanner(tracker, settings);
        commands = new Commands(this);
        updateAlert = new UpdateAlert(this);
        var command = Objects.requireNonNull(getCommand("eritemclear"), "plugin.yml: eritemclear отсутствует");
        command.setExecutor(commands); command.setTabCompleter(commands);
        getServer().getPluginManager().registerEvents(new ItemEvents(tracker), this);
        getServer().getPluginManager().registerEvents(this, this);
        scanner.restart(getServer().getWorlds());
        task = getServer().getScheduler().runTaskTimer(this, () -> {
            scanner.tick(); commands.tick(); tracker.tick();
        }, 1L, 1L);
        new Banner(this).print("ЗАПУЩЕН");
        updateAlert.setEnabled(settings.isUpdateCheckEnabled());
        if (settings.isUpdateCheckEnabled()) updateAlert.check();
    }

    @Override public void onDisable() {
        if (task != null) { task.cancel(); task = null; }
        if (commands != null) commands.close();
        if (scanner != null) scanner.close();
        if (updateAlert != null) updateAlert.close();
        if (tracker != null) tracker.close();
    }

    @EventHandler public void onPlayerJoin(PlayerJoinEvent event) {
        if (updateAlert != null) updateAlert.notifyIfAvailable(event.getPlayer());
    }

    public void loadConfiguration() {
        settings.load();
        tracker.reload();
        scanner.restart(getServer().getWorlds());
        updateAlert.setEnabled(settings.isUpdateCheckEnabled());
        if (settings.isUpdateCheckEnabled()) updateAlert.check();
    }

    public Settings getSettings() { return settings; }
    public ItemTracker getItemTracker() { return tracker; }
    public String getUpdateStatus() { return updateAlert == null ? "отключено" : updateAlert.getStatus(); }
}
