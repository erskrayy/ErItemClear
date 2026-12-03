package net.erskrayy.eritemclear.config;

import net.erskrayy.eritemclear.BetterItemClear;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MigrationTest {
    @TempDir
    Path directory;

    @Test
    void legacyMigrationBacksUpOriginalAndKeepsUnknownKeysAndUserValues() throws Exception {
        Path file = write("# original comment\ndefault-time: 75\ncustom-addon:\n  token: keep-me\n"
                + "holograms:\n  enabled: false\nmessages:\n  prefix: '[mine] '\n");
        String original = Files.readString(file);
        YamlConfiguration config = read(file);
        ConfigurationMigration.migrate(file, config);

        assertEquals(original, Files.readString(directory.resolve("config.yml.bak")));
        YamlConfiguration migrated = read(file);
        assertEquals(2, migrated.getInt("config-version"));
        assertEquals(75, migrated.getInt("default-time"));
        assertEquals("keep-me", migrated.getString("custom-addon.token"));
        assertEquals("[mine] ", migrated.getString("messages.prefix"));
        assertFalse(migrated.getBoolean("holograms.enabled"));
        assertEquals(1000, migrated.getInt("holograms.max-active"));
        assertEquals(256, migrated.getInt("tracking.batch-size"));
        assertEquals(4, migrated.getInt("tracking.scan-chunks-per-tick"));
        assertTrue(migrated.getBoolean("update-check.enabled"));
        assertEquals(List.of(), migrated.getStringList("excluded-worlds"));
        try (var files = Files.list(directory)) {
            assertEquals(2, files.count(), "temporary files must be cleaned up");
        }
    }

    @Test
    void versionTwoIsNotRewrittenAndOriginalBackupSurvivesRepeatedMigration() throws Exception {
        Path file = write("default-time: 60\n");
        ConfigurationMigration.migrate(file, read(file));
        String backup = Files.readString(directory.resolve("config.yml.bak"));
        String migrated = Files.readString(file);
        ConfigurationMigration.migrate(file, read(file));
        assertEquals(migrated, Files.readString(file));
        assertEquals(backup, Files.readString(directory.resolve("config.yml.bak")));
    }

    @Test
    void invalidConfigurationIsRejectedBeforeBackupOrRewrite() throws Exception {
        Path file = write("default-time: -1\ncustom: preserve\n");
        String original = Files.readString(file);
        ConfigurationException exception = assertThrows(ConfigurationException.class,
                () -> ConfigurationMigration.migrate(file, read(file)));
        assertTrue(exception.getMessage().contains("default-time"));
        assertEquals(original, Files.readString(file));
        assertFalse(Files.exists(directory.resolve("config.yml.bak")));
    }

    @Test
    void diskLoadReadsStrictYamlAndLeavesSnapshotAndBrokenFileUntouched() throws Exception {
        Path file = write("config-version: 2\ndefault-time: 90\n");
        Settings settings = diskSettings();
        settings.load();
        assertEquals(90, settings.getDefaultTime());
        String broken = "default-time: [broken\n";
        Files.writeString(file, broken);
        ConfigurationException exception = assertThrows(ConfigurationException.class, settings::load);
        assertTrue(exception.getMessage().contains("config.yml"));
        assertEquals(90, settings.getDefaultTime());
        assertEquals(broken, Files.readString(file));
        assertFalse(Files.exists(directory.resolve("config.yml.bak")));
    }

    @Test
    void invalidDiskReloadDoesNotMigrateOrPublishAnySettings() throws Exception {
        Path file = write("config-version: 2\ndefault-time: 90\n");
        Settings settings = diskSettings();
        settings.load();
        String invalid = "default-time: 30\nnbt-exclusions:\n  keys: [broken]\n";
        Files.writeString(file, invalid);
        assertThrows(ConfigurationException.class, settings::load);
        assertEquals(90, settings.getDefaultTime());
        assertEquals(invalid, Files.readString(file));
        assertFalse(Files.exists(directory.resolve("config.yml.bak")));
    }

    @Test
    void failedBackupLeavesBothFileAndActiveSnapshotUnchanged() throws Exception {
        Path file = write("config-version: 2\ndefault-time: 90\n");
        Settings settings = diskSettings();
        settings.load();
        String legacy = "default-time: 30\n";
        Files.writeString(file, legacy);
        Files.createDirectory(directory.resolve("config.yml.bak"));
        assertThrows(ConfigurationException.class, settings::load);
        assertEquals(90, settings.getDefaultTime());
        assertEquals(legacy, Files.readString(file));
        try (var files = Files.list(directory)) {
            assertEquals(2, files.count(), "failed writes must clean up temporary files");
        }
    }

    @Test
    void diskLoadPublishesOnlyAfterSuccessfulMigration() throws Exception {
        Path file = write("default-time: 120\n");
        Settings settings = diskSettings();
        settings.load();
        assertEquals(120, settings.getDefaultTime());
        assertEquals(2, read(file).getInt("config-version"));
        assertEquals("default-time: 120\n", Files.readString(directory.resolve("config.yml.bak")));
    }

    @Test
    void migrationAddsCommandMessagesWhilePreservingLegacyUserTemplates() throws Exception {
        Path file = write("messages:\n  info-total: 'Legacy total: {total}'\n  clear-success: 'Legacy clear: {count}'\n");
        ConfigurationMigration.migrate(file, read(file));
        YamlConfiguration migrated = read(file);
        assertEquals("Legacy total: {total}", migrated.getString("messages.info-total"));
        assertEquals("Legacy clear: {count}", migrated.getString("messages.clear-success"));
        assertTrue(migrated.getString("messages.reload-error", "").contains("{error}"));
        assertFalse(migrated.getString("messages.clear-none", "").isBlank());
        assertTrue(migrated.getString("messages.clear-running", "").contains("{processed}"));
        assertTrue(migrated.getString("messages.clear-started", "").contains("{total}"));
    }

    private Settings diskSettings() {
        BetterItemClear plugin = mock(BetterItemClear.class);
        when(plugin.getDataFolder()).thenReturn(directory.toFile());
        // Deliberately differs from the on-disk config: load must not use Bukkit's cached copy.
        YamlConfiguration cached = new YamlConfiguration();
        cached.set("default-time", 15);
        when(plugin.getConfig()).thenReturn(cached);
        return new Settings(plugin);
    }

    private Path write(String content) throws Exception {
        Path file = directory.resolve("config.yml");
        Files.writeString(file, content);
        return file;
    }

    private YamlConfiguration read(Path file) throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        config.load(file.toFile());
        return config;
    }
}
