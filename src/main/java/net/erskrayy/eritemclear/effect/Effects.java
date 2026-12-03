package net.erskrayy.eritemclear.effect;

import net.erskrayy.eritemclear.config.Settings;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Item;
import org.bukkit.plugin.java.JavaPlugin;

public class Effects {

    private final Settings settings;

    public Effects(JavaPlugin plugin, Settings settings) {
        this.settings = settings;
    }

    public void play(Item item) {
        if (!settings.isEffectsEnabled()) return;

        String type = settings.getEffectType();
        Location loc = item.getLocation();
        boolean wantsParticle = type.equals("PARTICLE") || type.equals("BOTH");
        boolean wantsSound = type.equals("SOUND") || type.equals("BOTH");

        if (wantsParticle) {
            Particle p = Particle.valueOf(settings.getParticle());
            item.getWorld().spawnParticle(p, loc, 10);
        }

        if (wantsSound) {
            item.getWorld().playSound(loc, settings.getSoundKey(), settings.getVolume(), settings.getPitch());
        }
    }
}
