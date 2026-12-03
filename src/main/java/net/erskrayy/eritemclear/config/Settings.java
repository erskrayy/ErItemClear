package net.erskrayy.eritemclear.config;

import net.erskrayy.eritemclear.BetterItemClear;
import net.erskrayy.eritemclear.effect.SoundNames;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Validates a complete candidate before publishing one immutable settings snapshot. */
public class Settings {
    static final int MAX_LIFETIME = 604800;
    static final Map<String, String> MESSAGE_DEFAULTS = Map.ofEntries(
            Map.entry("prefix", "&8[&bErItemClear&8] "),
            Map.entry("no-permission", "&cУ вас нет прав!"),
            Map.entry("reload-success", "&aКонфигурация успешно перезагружена!"),
            Map.entry("reload-failed", "&cНе удалось перезагрузить конфигурацию: {error}"),
            Map.entry("reload-error", "&cНе удалось перезагрузить конфигурацию: {error}"),
            Map.entry("clear-success", "&aОчищено сущностей: &f{entities}&a, предметов: &f{items}&a. Ошибок: &f{errors}"),
            Map.entry("usage", "&fИспользование: &a/eic help &7| &a/eic reload &7| &a/eic clear [world] &7| &a/eic info [world] &7| &a/eic status &7| &a/eic cancel"),
            Map.entry("help", "&fКоманды: &a/eic help, reload, info [world], clear [world], cancel, status"),
            Map.entry("unknown-command", "&cНеизвестная команда. Используйте /eic help."),
            Map.entry("invalid-world", "&cМир не найден: {world}"),
            Map.entry("info-header", "&8=== &bErItemClear Info &8==="),
            Map.entry("info-total", "&fВсего в трекинге: &a{entities} &fсущностей, &a{items} &fпредметов"),
            Map.entry("info-material", "&f{material}&8: &a{entities} &fсущностей, &a{items} &fпредметов"),
            Map.entry("info-footer", "&8===================="),
            Map.entry("info-empty", "&7Отслеживаемых предметов нет."),
            Map.entry("clear-started", "&aНачата очистка: &f{total} &aсущностей."),
            Map.entry("clear-in-progress", "&eОчистка уже выполняется: {processed}/{total}."),
            Map.entry("clear-running", "&eОчистка уже выполняется: {processed}/{total}."),
            Map.entry("clear-progress", "&eОчистка: {processed}/{total}, удалено: {count}."),
            Map.entry("clear-cancelled", "&eОчистка отменена. Удалено сущностей: {count}, предметов: {items}."),
            Map.entry("no-clear-running", "&7Активной очистки нет."),
            Map.entry("clear-none", "&7Активной очистки нет."),
            Map.entry("status", "&bErItemClear {version}&f: сущностей {entities}, голограмм {holograms}, очистка {processed}/{total}, обновления {update}, проход {duration} мс, ошибок {errors}."),
            Map.entry("update-available", "&eДоступна новая версия ErItemClear: {version}. Текущая: {current}. {url}"),
            Map.entry("update-current", "&7Версия ErItemClear: {current}"),
            Map.entry("update-failed", "&cНе удалось проверить обновления: {error}"));

    private final BetterItemClear plugin;
    private volatile Snapshot snapshot = readSnapshot(new YamlConfiguration());

    public Settings(BetterItemClear plugin) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
    }

    /** Uses strict YAML loading: Bukkit reloadConfig() logs and swallows parse errors. */
    public void load() {
        File folder = plugin.getDataFolder();
        if (folder == null) {
            // Existing consumers also use Settings with an in-memory plugin configuration.
            load(plugin.getConfig());
            return;
        }
        Path file = folder.toPath().resolve("config.yml");
        YamlConfiguration candidate = new YamlConfiguration();
        try {
            candidate.load(file.toFile());
        } catch (IOException | InvalidConfigurationException ex) {
            throw new ConfigurationException("config.yml", "не удалось загрузить YAML: " + ex.getMessage(), ex);
        }
        Snapshot validated = readSnapshot(candidate);
        ConfigurationMigration.migrate(file, candidate);
        snapshot = validated;
    }

    /** Loads without disk access or retaining references to the supplied configuration. */
    public void load(ConfigurationSection configuration) {
        snapshot = readSnapshot(configuration);
    }

    static Snapshot readSnapshot(ConfigurationSection configuration) {
        if (configuration == null) {
            throw new ConfigurationException("config.yml", "ожидается секция настроек");
        }
        Validator cfg = new Validator(configuration);
        for (String path : List.of("clear-custom", "world-times", "exclusions", "nbt-exclusions", "effects",
                "messages", "holograms", "tracking", "update-check")) {
            cfg.section(path);
        }
        cfg.integer("config-version", 1, 1, 2);
        int defaultTime = cfg.integer("default-time", 60, 1, MAX_LIFETIME);
        String hologramFormat = cfg.string("hologram-format", "&#FB9C08🔥 &n{time}&r сек &7(x{count})");
        boolean customEnabled = cfg.bool("clear-custom.enabled", true);
        Map<String, Integer> customTimes = cfg.times("clear-custom.materials", true);
        boolean worldTimesEnabled = cfg.bool("world-times.enabled", false);
        Map<String, Integer> worldTimes = cfg.times("world-times.worlds", false);
        boolean exclusionsEnabled = cfg.bool("exclusions.enabled", false);
        boolean whitelistMode = cfg.bool("exclusions.whitelist-mode", false);
        Set<String> excludedMaterials = new LinkedHashSet<>();
        for (String raw : cfg.strings("exclusions.materials")) {
            excludedMaterials.add(material(raw, "exclusions.materials"));
        }
        boolean nbtEnabled = cfg.bool("nbt-exclusions.enabled", false);
        List<NamespacedKey> nbtKeys = new ArrayList<>();
        for (String raw : cfg.strings("nbt-exclusions.keys")) {
            if (!raw.matches("[a-z0-9._-]+:[a-z0-9/._-]+")) {
                throw new ConfigurationException("nbt-exclusions.keys", "ожидается namespace:key, получено '" + raw + "'");
            }
            NamespacedKey key = NamespacedKey.fromString(raw);
            if (key == null) {
                throw new ConfigurationException("nbt-exclusions.keys", "некорректный namespace:key: '" + raw + "'");
            }
            nbtKeys.add(key);
        }
        boolean effectsEnabled = cfg.bool("effects.enabled", false);
        String effectType = cfg.string("effects.effect-type", "PARTICLE").toUpperCase(Locale.ROOT);
        if (!Set.of("PARTICLE", "SOUND", "BOTH").contains(effectType)) {
            throw new ConfigurationException("effects.effect-type", "ожидается PARTICLE, SOUND или BOTH");
        }
        String particle = cfg.enumName("effects.particle", "CLOUD", Particle.class);
        String sound = cfg.string("effects.sound", "ENTITY_ITEM_PICKUP").toUpperCase(Locale.ROOT);
        String soundKey;
        try {
            soundKey = SoundNames.resolve(sound).toString();
        } catch (IllegalArgumentException ex) {
            throw new ConfigurationException("effects.sound", ex.getMessage());
        }
        float volume = cfg.decimal("effects.volume", 1, 0, 16);
        float pitch = cfg.decimal("effects.pitch", 1, 0, 2);
        boolean hologramsEnabled = cfg.bool("holograms.enabled", true);
        int maxHolograms = cfg.integer("holograms.max-active", 1000, 1, 100000);
        int batchSize = cfg.integer("tracking.batch-size", 256, 1, 65536);
        int scanChunks = cfg.integer("tracking.scan-chunks-per-tick", 4, 1, 1024);
        Set<String> excludedWorlds = new LinkedHashSet<>();
        for (String world : cfg.strings("excluded-worlds")) {
            validateWorld(world, "excluded-worlds");
            excludedWorlds.add(world);
        }
        boolean updateEnabled = cfg.bool("update-check.enabled", true);
        Map<String, String> messages = new LinkedHashMap<>(MESSAGE_DEFAULTS);
        ConfigurationSection messageSection = cfg.section("messages");
        if (messageSection != null) {
            for (Map.Entry<String, Object> entry : messageSection.getValues(false).entrySet()) {
                if (!(entry.getValue() instanceof String value)) {
                    throw new ConfigurationException("messages." + entry.getKey(), "ожидается строка");
                }
                messages.put(entry.getKey(), value);
            }
        }
        return new Snapshot(defaultTime, hologramFormat, customEnabled, Map.copyOf(customTimes),
                worldTimesEnabled, Map.copyOf(worldTimes), exclusionsEnabled, whitelistMode, Set.copyOf(excludedMaterials),
                nbtEnabled, List.copyOf(nbtKeys), effectsEnabled, effectType, particle, sound, soundKey, volume, pitch,
                hologramsEnabled, maxHolograms, batchSize, scanChunks, Set.copyOf(excludedWorlds), updateEnabled,
                Map.copyOf(messages));
    }

    private static String material(String raw, String path) {
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        try {
            Material.valueOf(normalized);
        } catch (IllegalArgumentException ex) {
            throw new ConfigurationException(path, "неизвестный материал '" + raw + "'");
        }
        return normalized;
    }

    private static void validateWorld(String world, String path) {
        if (world.isBlank() || !world.equals(world.trim()) || world.length() > 255
                || world.equals(".") || world.equals("..") || world.contains("/") || world.contains("\\")
                || world.contains(":") || world.codePoints().anyMatch(Character::isISOControl)) {
            throw new ConfigurationException(path, "некорректное имя мира '" + world + "'");
        }
    }

    private static final class Validator {
        private final ConfigurationSection cfg;

        private Validator(ConfigurationSection cfg) { this.cfg = cfg; }

        private ConfigurationSection section(String path) {
            Object value = cfg.get(path);
            if (value == null) return null;
            if (value instanceof ConfigurationSection section) return section;
            throw new ConfigurationException(path, "ожидается секция");
        }

        private String string(String path, String fallback) {
            Object value = cfg.get(path);
            if (value == null) return fallback;
            if (value instanceof String string) return string;
            throw new ConfigurationException(path, "ожидается строка");
        }

        private boolean bool(String path, boolean fallback) {
            Object value = cfg.get(path);
            if (value == null) return fallback;
            if (value instanceof Boolean bool) return bool;
            throw new ConfigurationException(path, "ожидается true или false");
        }

        private int integer(String path, int fallback, int min, int max) {
            Object value = cfg.get(path);
            return value == null ? fallback : integerValue(value, path, min, max);
        }

        private int integerValue(Object value, String path, int min, int max) {
            if (!(value instanceof Byte || value instanceof Short || value instanceof Integer
                    || value instanceof Long || value instanceof BigInteger)) {
                throw new ConfigurationException(path, "ожидается целое число от " + min + " до " + max);
            }
            BigInteger number = new BigInteger(value.toString());
            if (number.compareTo(BigInteger.valueOf(min)) < 0 || number.compareTo(BigInteger.valueOf(max)) > 0) {
                throw new ConfigurationException(path, "ожидается целое число от " + min + " до " + max);
            }
            return number.intValue();
        }

        private float decimal(String path, float fallback, float min, float max) {
            Object value = cfg.get(path);
            if (value == null) return fallback;
            if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue())
                    || number.doubleValue() < min || number.doubleValue() > max) {
                throw new ConfigurationException(path, "ожидается конечное число от " + min + " до " + max);
            }
            return number.floatValue();
        }

        private <E extends Enum<E>> String enumName(String path, String fallback, Class<E> type) {
            String name = string(path, fallback).toUpperCase(Locale.ROOT);
            try {
                Enum.valueOf(type, name);
            } catch (IllegalArgumentException ex) {
                throw new ConfigurationException(path, "неизвестное значение '" + name + "'");
            }
            return name;
        }

        private List<String> strings(String path) {
            Object value = cfg.get(path);
            if (value == null) return List.of();
            if (!(value instanceof List<?> list)) {
                throw new ConfigurationException(path, "ожидается список строк");
            }
            List<String> result = new ArrayList<>();
            for (int index = 0; index < list.size(); index++) {
                if (!(list.get(index) instanceof String string)) {
                    throw new ConfigurationException(path + "[" + index + "]", "ожидается строка");
                }
                result.add(string);
            }
            return result;
        }

        private Map<String, Integer> times(String path, boolean materials) {
            ConfigurationSection section = section(path);
            Map<String, Integer> result = new LinkedHashMap<>();
            if (section == null) return result;
            for (Map.Entry<String, Object> entry : section.getValues(false).entrySet()) {
                String key = entry.getKey();
                String valuePath = path + "." + key;
                if (materials) key = material(key, valuePath);
                else validateWorld(key, valuePath);
                int lifetime = integerValue(entry.getValue(), valuePath, 1, MAX_LIFETIME);
                if (result.putIfAbsent(key, lifetime) != null) {
                    throw new ConfigurationException(valuePath, "повторяющийся материал после нормализации");
                }
            }
            return result;
        }
    }

    record Snapshot(int defaultTime, String hologramFormat, boolean clearCustomEnabled, Map<String, Integer> customTimes,
                    boolean worldTimesEnabled, Map<String, Integer> worldTimes, boolean exclusionsEnabled,
                    boolean whitelistMode, Set<String> excludedMaterials, boolean nbtExclusionsEnabled,
                    List<NamespacedKey> nbtExclusionKeys, boolean effectsEnabled, String effectType, String particle,
                    String sound, String soundKey, float volume, float pitch, boolean hologramsEnabled, int maxHolograms,
                    int batchSize, int scanChunksPerTick, Set<String> excludedWorlds, boolean updateCheckEnabled,
                    Map<String, String> messages) { }

    public int getDefaultTime() { return snapshot.defaultTime(); }
    public String getHologramFormat() { return snapshot.hologramFormat(); }
    public boolean isClearCustomEnabled() { return snapshot.clearCustomEnabled(); }
    public Map<String, Integer> getCustomTimes() { return snapshot.customTimes(); }
    public String getPrefix() { return message("prefix"); }
    public String getMsgNoPerm() { return message("no-permission"); }
    public String getMsgReload() { return message("reload-success"); }
    public String getMsgClearSuccess() { return message("clear-success"); }
    public String getMsgUsage() { return message("usage"); }
    public String getMsgInfoHeader() { return message("info-header"); }
    public String getMsgInfoTotal() { return message("info-total"); }
    public String getMsgInfoMaterial() { return message("info-material"); }
    public String getMsgInfoFooter() { return message("info-footer"); }
    public boolean isWorldTimesEnabled() { return snapshot.worldTimesEnabled(); }
    public Map<String, Integer> getWorldTimes() { return snapshot.worldTimes(); }
    public boolean isExclusionsEnabled() { return snapshot.exclusionsEnabled(); }
    public boolean isWhitelistMode() { return snapshot.whitelistMode(); }
    public Set<String> getExcludedMaterials() { return snapshot.excludedMaterials(); }
    public boolean isNbtExclusionsEnabled() { return snapshot.nbtExclusionsEnabled(); }
    public List<NamespacedKey> getNbtExclusionKeys() { return snapshot.nbtExclusionKeys(); }
    public boolean isEffectsEnabled() { return snapshot.effectsEnabled(); }
    public String getEffectType() { return snapshot.effectType(); }
    public String getParticle() { return snapshot.particle(); }
    public String getSound() { return snapshot.sound(); }
    public String getSoundKey() { return snapshot.soundKey(); }
    public float getVolume() { return snapshot.volume(); }
    public float getPitch() { return snapshot.pitch(); }
    public boolean getHologramsEnabled() { return snapshot.hologramsEnabled(); }
    public int getMaxHolograms() { return snapshot.maxHolograms(); }
    public int getBatchSize() { return snapshot.batchSize(); }
    public int getScanChunksPerTick() { return snapshot.scanChunksPerTick(); }
    public Set<String> getExcludedWorlds() { return snapshot.excludedWorlds(); }
    public boolean isUpdateCheckEnabled() { return snapshot.updateCheckEnabled(); }
    public String message(String name) { return snapshot.messages().getOrDefault(name, ""); }

    public Integer getCustomTime(String materialName) {
        Snapshot current = snapshot;
        if (!current.clearCustomEnabled()) return null;
        return current.customTimes().get(materialName.toUpperCase(Locale.ROOT));
    }
}
