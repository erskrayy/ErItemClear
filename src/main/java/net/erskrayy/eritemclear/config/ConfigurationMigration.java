package net.erskrayy.eritemclear.config;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

/** Writes a validated legacy configuration without overwriting its original backup. */
public final class ConfigurationMigration {
    private ConfigurationMigration() { }

    public static void migrate(Path file, YamlConfiguration configuration) {
        Settings.readSnapshot(configuration);
        if (configuration.getInt("config-version", 1) == 2) return;

        Path temporary = null;
        try {
            YamlConfiguration migrated = new YamlConfiguration();
            migrated.loadFromString(configuration.saveToString());
            migrated.set("config-version", 2);
            setMissing(migrated, "holograms.enabled", true);
            setMissing(migrated, "holograms.max-active", 1000);
            setMissing(migrated, "tracking.batch-size", 256);
            setMissing(migrated, "tracking.scan-chunks-per-tick", 4);
            setMissing(migrated, "excluded-worlds", List.of());
            setMissing(migrated, "update-check.enabled", true);
            Settings.MESSAGE_DEFAULTS.forEach((name, value) -> setMissing(migrated, "messages." + name, value));

            Path target = file.toAbsolutePath();
            temporary = Files.createTempFile(target.getParent(), ".eritemclear-config-", ".tmp");
            Files.writeString(temporary, migrated.saveToString(), StandardCharsets.UTF_8);
            Path backup = target.resolveSibling(target.getFileName() + ".bak");
            if (Files.exists(backup)) {
                if (!Files.isRegularFile(backup)) {
                    throw new IOException("резервная копия не является файлом: " + backup);
                }
            } else {
                Files.copy(target, backup);
            }
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | InvalidConfigurationException ex) {
            throw new ConfigurationException("config.yml", "не удалось сохранить миграцию: " + ex.getMessage(), ex);
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException ignored) {
                    // A cleanup failure must not hide the original write failure or an applied migration.
                }
            }
        }
    }

    private static void setMissing(YamlConfiguration configuration, String path, Object value) {
        if (!configuration.contains(path)) configuration.set(path, value);
    }
}
