package net.erskrayy.eritemclear.effect;

import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;

import java.util.Locale;

/** Resolves legacy enum-style names without linking to Sound's changing enum/interface API. */
public final class SoundNames {
    private SoundNames() { }

    public static NamespacedKey resolve(String configuredName) {
        return resolve(configuredName, Registry.SOUNDS);
    }

    static NamespacedKey resolve(String configuredName, Iterable<? extends Keyed> sounds) {
        String normalized = configuredName.toUpperCase(Locale.ROOT);
        for (Keyed sound : sounds) {
            NamespacedKey key = sound.getKey();
            if (key.toString().equalsIgnoreCase(configuredName)
                    || (key.getNamespace().equals(NamespacedKey.MINECRAFT)
                    && key.getKey().replace('.', '_').toUpperCase(Locale.ROOT).equals(normalized))) {
                return key;
            }
        }
        throw new IllegalArgumentException("неизвестный звук '" + configuredName + "'");
    }
}
