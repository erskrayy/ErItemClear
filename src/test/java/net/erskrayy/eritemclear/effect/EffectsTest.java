package net.erskrayy.eritemclear.effect;

import net.erskrayy.eritemclear.ItemTestSupport;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class EffectsTest extends ItemTestSupport {
    @Test void legacySoundNamePlaysByNamespacedKeyWithoutDependingOnSoundEnum() {
        var cfg = new YamlConfiguration();
        cfg.set("effects.enabled", true); cfg.set("effects.effect-type", "SOUND");
        cfg.set("effects.sound", "MUSIC_DISC_13"); settings.load(cfg);
        var drop = spy(item()); var observedWorld = spy(world); doReturn(observedWorld).when(drop).getWorld();
        effects.play(drop);
        verify(observedWorld).playSound(any(Location.class), eq("minecraft:music_disc.13"), eq(1f), eq(1f));
        verify(observedWorld, never()).playSound(any(Location.class), any(Sound.class), anyFloat(), anyFloat());
    }
}
