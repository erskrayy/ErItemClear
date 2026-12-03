package net.erskrayy.eritemclear.effect;

import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SoundNamesTest {
    @Test void everyLegacyEnumNameStillResolvesToItsOriginalMinecraftKey() {
        for (org.bukkit.Sound sound : org.bukkit.Sound.values()) {
            assertEquals(sound.getKey(), SoundNames.resolve(sound.name()), sound.name());
        }
    }

    @Test void legacyNamesResolveRegistryEntriesThatAreNotEnums() {
        Keyed pickup = () -> NamespacedKey.minecraft("entity.item.pickup");
        Keyed disc = () -> NamespacedKey.minecraft("music_disc.13");
        var entries = List.of(pickup, disc);
        assertEquals(NamespacedKey.minecraft("entity.item.pickup"), SoundNames.resolve("entity_item_pickup", entries));
        assertEquals(NamespacedKey.minecraft("music_disc.13"), SoundNames.resolve("MUSIC_DISC_13", entries));
        assertEquals(NamespacedKey.minecraft("music_disc.13"), SoundNames.resolve("minecraft:music_disc.13", entries));
        assertThrows(IllegalArgumentException.class, () -> SoundNames.resolve("MISSING_SOUND", entries));
    }
}
