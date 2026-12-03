package net.erskrayy.eritemclear.item;

import net.erskrayy.eritemclear.config.Settings;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.entity.Item;
import java.util.Locale;

public class Filter {

    private final Settings settings;

    public Filter(Settings settings) {
        this.settings = settings;
    }

    public boolean isExcluded(ItemStack stack, String materialName) {
        if (hasExcludedNbt(stack)) return true;

        if (!settings.isExclusionsEnabled()) return false;

        boolean isInList = settings.getExcludedMaterials().contains(materialName.toUpperCase(Locale.ROOT));
        return settings.isWhitelistMode() != isInList;
    }

    public boolean isExcluded(Item item) {
        return settings.getExcludedWorlds().contains(item.getWorld().getName())
                || isExcluded(item.getItemStack(), item.getItemStack().getType().name());
    }

    private boolean hasExcludedNbt(ItemStack stack) {
        if (!settings.isNbtExclusionsEnabled() || settings.getNbtExclusionKeys().isEmpty() || stack == null) return false;

        ItemMeta meta = stack.getItemMeta();
        if (meta == null) return false;

        PersistentDataContainer container = meta.getPersistentDataContainer();
        for (NamespacedKey key : settings.getNbtExclusionKeys()) {
            if (container.has(key)) {
                return true;
            }
        }
        return false;
    }
}
