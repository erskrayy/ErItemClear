package net.erskrayy.eritemclear.item;

import net.erskrayy.eritemclear.ItemTestSupport;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.Test;

import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class FilterTest extends ItemTestSupport {
    @Test void materialBlacklistAndWhitelistHaveOppositeMeaning() {
        var cfg = new YamlConfiguration(); cfg.set("exclusions.enabled", true);
        cfg.set("exclusions.materials", List.of("stone")); settings.load(cfg);
        var item = item(); tracker.track(item); assertEquals(0, tracker.size());
        cfg.set("exclusions.whitelist-mode", true); settings.load(cfg);
        tracker.track(item); assertEquals(1, tracker.size());
    }

    @Test void stackPdcProtectsAnOtherwiseWhitelistedMaterial() {
        var cfg = new YamlConfiguration(); cfg.set("exclusions.enabled", true);
        cfg.set("exclusions.whitelist-mode", true); cfg.set("exclusions.materials", List.of("STONE"));
        cfg.set("nbt-exclusions.enabled", true); cfg.set("nbt-exclusions.keys", List.of("custom:protected"));
        settings.load(cfg); var item = item(); var stack = item.getItemStack(); var meta = stack.getItemMeta();
        meta.getPersistentDataContainer().set(NamespacedKey.fromString("custom:protected"), PersistentDataType.BYTE, (byte) 1);
        stack.setItemMeta(meta); item.setItemStack(stack); tracker.track(item);
        assertEquals(0, tracker.size()); assertFalse(item.getPersistentDataContainer().has(ItemTracker.DEADLINE_KEY));
    }

    @Test void materialLifetimeTakesPriorityOverWorldThenDefault() {
        var cfg = new YamlConfiguration(); cfg.set("default-time", 10); cfg.set("world-times.enabled", true);
        cfg.set("world-times.worlds.world", 20); cfg.set("clear-custom.enabled", true);
        cfg.set("clear-custom.materials.stone", 30); settings.load(cfg);
        var lifetime = new Lifetime(settings);
        assertEquals(30, lifetime.calculate("STONE", "world"));
        assertEquals(20, lifetime.calculate("DIRT", "world"));
        assertEquals(10, lifetime.calculate("DIRT", "other"));
    }
}
