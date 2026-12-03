package net.erskrayy.eritemclear.config;

import net.erskrayy.eritemclear.BetterItemClear;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SettingsTest {
    private YamlConfiguration config;
    private Settings settings;

    @BeforeEach
    void setUp() {
        config = new YamlConfiguration();
        BetterItemClear plugin = mock(BetterItemClear.class);
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.getLogger()).thenReturn(Logger.getLogger("SettingsTest"));
        settings = new Settings(plugin);
        settings.load();
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 604801})
    void rejectsOutOfRangeLifetimeWithoutReplacingPreviousSettings(int lifetime) {
        config.set("default-time", lifetime);
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, settings::load),
                () -> assertEquals(60, settings.getDefaultTime()));
    }

    @Test
    void rejectsNumericStringsInsteadOfSilentlyUsingDefaults() {
        config.set("default-time", "90");
        assertThrows(IllegalArgumentException.class, settings::load);
        assertEquals(60, settings.getDefaultTime());
    }

    @Test
    void rejectsBooleanStringsInsteadOfSilentlyUsingDefaults() {
        config.set("clear-custom.enabled", "false");
        assertThrows(IllegalArgumentException.class, settings::load);
        assertTrue(settings.isClearCustomEnabled());
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing_namespace", "Bad:key", "namespace:", ":key", "a:b:c", "a:bad key"})
    void rejectsMalformedPdcKeysEvenWhenExclusionsDisabled(String key) {
        config.set("nbt-exclusions.keys", List.of(key));
        assertThrows(IllegalArgumentException.class, settings::load);
        assertTrue(settings.getNbtExclusionKeys().isEmpty());
    }

    @Test
    void failedReloadPreservesEveryPreviouslyPublishedCollection() {
        config.set("clear-custom.materials.DIAMOND", 120);
        config.set("world-times.worlds.world", 180);
        config.set("exclusions.materials", List.of("STONE"));
        config.set("nbt-exclusions.keys", List.of("custom:id"));
        settings.load();
        Map<String, Integer> previous = settings.getCustomTimes();

        config.set("default-time", 90);
        config.set("clear-custom.materials.DIAMOND", 30);
        config.set("world-times.worlds.world", 45);
        config.set("exclusions.materials", List.of("DIRT"));
        config.set("nbt-exclusions.keys", List.of("broken key"));
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, settings::load),
                () -> assertEquals(60, settings.getDefaultTime()),
                () -> assertEquals(Map.of("DIAMOND", 120), settings.getCustomTimes()),
                () -> assertEquals(Map.of("world", 180), settings.getWorldTimes()),
                () -> assertEquals(Set.of("STONE"), settings.getExcludedMaterials()),
                () -> assertEquals("custom:id", settings.getNbtExclusionKeys().getFirst().toString()),
                () -> assertEquals(Map.of("DIAMOND", 120), previous));
    }

    @Test
    void materialNormalizationDoesNotDependOnProcessLocale() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            config.set("clear-custom.materials.diamond", 120);
            config.set("exclusions.materials", List.of("diamond"));
            settings.load();
            assertEquals(Map.of("DIAMOND", 120), settings.getCustomTimes());
            assertEquals(120, settings.getCustomTime("diamond"));
            assertEquals(Set.of("DIAMOND"), settings.getExcludedMaterials());
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    void returnedCollectionsCannotChangeTheActiveConfiguration() {
        config.set("clear-custom.materials.DIAMOND", 120);
        config.set("world-times.worlds.world", 180);
        config.set("exclusions.materials", List.of("STONE"));
        config.set("nbt-exclusions.keys", List.of("custom:id"));
        settings.load();
        assertAll(
                () -> assertThrows(UnsupportedOperationException.class, () -> settings.getCustomTimes().clear()),
                () -> assertThrows(UnsupportedOperationException.class, () -> settings.getWorldTimes().clear()),
                () -> assertThrows(UnsupportedOperationException.class, () -> settings.getExcludedMaterials().clear()),
                () -> assertThrows(UnsupportedOperationException.class, () -> settings.getNbtExclusionKeys().clear()));
    }

    @Test
    void emptyConfigurationProvidesCompatibleAndBoundedDefaults() {
        settings.load(new YamlConfiguration());
        assertAll(
                () -> assertEquals(60, settings.getDefaultTime()),
                () -> assertTrue(settings.isClearCustomEnabled()),
                () -> assertFalse(settings.isWorldTimesEnabled()),
                () -> assertFalse(settings.isExclusionsEnabled()),
                () -> assertFalse(settings.isNbtExclusionsEnabled()),
                () -> assertFalse(settings.isEffectsEnabled()),
                () -> assertTrue(settings.getHologramsEnabled()),
                () -> assertEquals(1000, settings.getMaxHolograms()),
                () -> assertEquals(256, settings.getBatchSize()),
                () -> assertEquals(4, settings.getScanChunksPerTick()),
                () -> assertTrue(settings.isUpdateCheckEnabled()),
                () -> assertTrue(settings.getExcludedWorlds().isEmpty()),
                () -> assertFalse(settings.message("reload-failed").isBlank()),
                () -> assertEquals(settings.getPrefix(), settings.message("prefix")),
                () -> assertEquals(settings.getMsgInfoTotal(), settings.message("info-total")));
    }

    @Test
    void legacyResourceLoadsIncludingEmptyYamlSections() throws Exception {
        YamlConfiguration legacy = new YamlConfiguration();
        try (var reader = new java.io.InputStreamReader(
                getClass().getResourceAsStream("/config.yml"), java.nio.charset.StandardCharsets.UTF_8)) {
            legacy.load(reader);
        }
        settings.load(legacy);
        assertEquals(60, settings.getDefaultTime());
        assertEquals(Map.of("world", 60), settings.getWorldTimes());
        assertTrue(settings.getCustomTimes().isEmpty());
        assertTrue(settings.getExcludedMaterials().isEmpty());
        assertTrue(settings.getNbtExclusionKeys().isEmpty());
    }

    @Test
    void successfulReloadDoesNotMutateOldSnapshotsOrRetainInputReferences() {
        config.set("clear-custom.materials.DIAMOND", 120);
        config.set("excluded-worlds", List.of("world"));
        settings.load(config);
        Map<String, Integer> previous = settings.getCustomTimes();
        Set<String> previousWorlds = settings.getExcludedWorlds();
        config.set("clear-custom.materials.DIAMOND", 30);
        config.set("excluded-worlds", List.of("World Two"));
        settings.load(config);
        config.set("clear-custom.materials.DIAMOND", 1);
        assertEquals(Map.of("DIAMOND", 120), previous);
        assertEquals(Set.of("world"), previousWorlds);
        assertEquals(Map.of("DIAMOND", 30), settings.getCustomTimes());
        assertEquals(Set.of("World Two"), settings.getExcludedWorlds());
        assertThrows(UnsupportedOperationException.class, () -> settings.getExcludedWorlds().clear());
    }

    @Test
    void validNewValuesMessagesAndCaseInsensitiveEffectEnumsAreApplied() {
        config.set("default-time", 604800);
        config.set("holograms.enabled", false);
        config.set("holograms.max-active", 25);
        config.set("tracking.batch-size", 2);
        config.set("tracking.scan-chunks-per-tick", 3);
        config.set("update-check.enabled", false);
        config.set("effects.effect-type", "both");
        config.set("effects.particle", "cloud");
        config.set("effects.sound", "entity_item_pickup");
        config.set("effects.volume", 0);
        config.set("effects.pitch", 2.0);
        config.set("messages.info-total", "&#123456{entities}/{items}");
        config.set("messages.custom-response", "&aCustom");
        settings.load(config);
        assertEquals(604800, settings.getDefaultTime());
        assertFalse(settings.getHologramsEnabled());
        assertEquals(25, settings.getMaxHolograms());
        assertEquals(2, settings.getBatchSize());
        assertEquals(3, settings.getScanChunksPerTick());
        assertFalse(settings.isUpdateCheckEnabled());
        assertEquals("BOTH", settings.getEffectType());
        assertEquals("CLOUD", settings.getParticle());
        assertEquals("ENTITY_ITEM_PICKUP", settings.getSound());
        assertEquals(0, settings.getVolume());
        assertEquals(2, settings.getPitch());
        assertEquals("&#123456{entities}/{items}", settings.getMsgInfoTotal());
        assertEquals("&aCustom", settings.message("custom-response"));
        assertEquals("", settings.message("unknown-key"));
    }

    @Test
    void validPdcKeysPreserveNamespaceAndPathWithoutAnArtificialLengthLimit() {
        String longKey = "a:" + "b".repeat(254);
        config.set("nbt-exclusions.keys", List.of("custom:items/valid.tag", longKey));
        settings.load(config);
        assertEquals("custom:items/valid.tag", settings.getNbtExclusionKeys().getFirst().toString());
        assertEquals(longKey, settings.getNbtExclusionKeys().get(1).toString());
    }

    @Test
    void actualYamlMaterialAliasesAreRejectedAfterNormalization() throws Exception {
        config.loadFromString("clear-custom:\n  materials:\n    diamond: 60\n    DIAMOND: 90\n");
        ConfigurationException exception = assertThrows(ConfigurationException.class, () -> settings.load(config));
        assertEquals("clear-custom.materials.DIAMOND", exception.getPath());
    }

    @Test
    void actualYamlWorldNameIsValidatedInsideTheWorldTimeSection() throws Exception {
        config.loadFromString("world-times:\n  worlds:\n    'bad/world': 60\n");
        ConfigurationException exception = assertThrows(ConfigurationException.class, () -> settings.load(config));
        assertEquals("world-times.worlds.bad/world", exception.getPath());
    }

    @Test
    void commandDefaultsProvideEveryIntegrationMessage() {
        for (String name : List.of("usage", "no-permission", "invalid-world", "status", "reload-success",
                "reload-error", "clear-none", "clear-cancelled", "clear-running", "clear-started", "clear-success",
                "info-header", "info-total", "info-material", "info-footer")) {
            assertFalse(settings.message(name).isBlank(), "missing message: " + name);
        }
    }

    @Test
    void commandStatisticsDefaultsShowEntitiesAndStackItemsSeparately() {
        for (String name : List.of("info-total", "info-material", "clear-success", "clear-cancelled")) {
            String rendered = settings.message(name).replace("{entities}", "2").replace("{items}", "10")
                    .replace("{total}", "2").replace("{count}", "2").replace("{material}", "STONE")
                    .replace("{errors}", "0");
            assertAll(name,
                    () -> assertTrue(rendered.contains("2"), rendered),
                    () -> assertTrue(rendered.contains("10"), rendered),
                    () -> assertFalse(rendered.contains("{"), rendered));
        }
    }

    @Test
    void commandProgressAndStatusUseTheAgreedPlaceholders() {
        assertTrue(settings.message("clear-started").replace("{total}", "7").contains("7"));
        String status = settings.message("status").replace("{version}", "2.0.0").replace("{entities}", "2")
                .replace("{holograms}", "1").replace("{errors}", "0").replace("{duration}", "5")
                .replace("{processed}", "3").replace("{total}", "4").replace("{update}", "enabled");
        assertFalse(status.contains("{"), status);
        assertTrue(status.contains("3/4"), status);
        assertTrue(settings.message("reload-error").replace("{error}", "broken YAML").contains("broken YAML"));
    }

    @Test
    void existingUserMessageTemplatesKeepTheirOriginalPlaceholders() {
        config.set("messages.info-total", "&aLegacy total: {total}");
        config.set("messages.clear-success", "&aLegacy cleared: {count}");
        settings.load(config);
        assertEquals("&aLegacy total: {total}", settings.getMsgInfoTotal());
        assertEquals("&aLegacy cleared: {count}", settings.getMsgClearSuccess());
    }

    @ParameterizedTest(name = "rejects {0} = {1}")
    @MethodSource("invalidValues")
    void validationReportsPathAndPreservesSnapshot(String path, Object value) {
        config.set(path, value);
        ConfigurationException exception = assertThrows(ConfigurationException.class, () -> settings.load(config));
        assertTrue(exception.getMessage().contains(path), exception.getMessage());
        assertEquals(60, settings.getDefaultTime());
        assertEquals(256, settings.getBatchSize());
    }

    private static Stream<Arguments> invalidValues() {
        Stream.Builder<Arguments> cases = Stream.builder();
        for (String path : List.of("clear-custom", "world-times", "exclusions", "nbt-exclusions", "effects",
                "messages", "holograms", "tracking", "update-check", "clear-custom.materials", "world-times.worlds")) {
            cases.add(Arguments.of(path, "not-a-section"));
        }
        for (String path : List.of("clear-custom.enabled", "world-times.enabled", "exclusions.enabled",
                "exclusions.whitelist-mode", "nbt-exclusions.enabled", "effects.enabled", "holograms.enabled", "update-check.enabled")) {
            cases.add(Arguments.of(path, "true"));
        }
        for (String path : List.of("default-time", "clear-custom.materials.STONE", "world-times.worlds.world")) {
            for (Object value : List.of(-1, 0, 604801, 1.5, "60", true)) {
                cases.add(Arguments.of(path, value));
            }
        }
        for (String path : List.of("holograms.max-active", "tracking.batch-size", "tracking.scan-chunks-per-tick")) {
            for (Object value : List.of(0, -1, Integer.MAX_VALUE, 1.5, "5")) {
                cases.add(Arguments.of(path, value));
            }
        }
        for (String path : List.of("excluded-worlds", "exclusions.materials", "nbt-exclusions.keys")) {
            cases.add(Arguments.of(path, "not-a-list"));
            cases.add(Arguments.of(path, List.of(123)));
        }
        cases.add(Arguments.of("config-version", 3));
        cases.add(Arguments.of("config-version", "2"));
        cases.add(Arguments.of("clear-custom.materials.NOT_A_MATERIAL", 60));
        cases.add(Arguments.of("exclusions.materials", List.of("NOT_A_MATERIAL")));
        cases.add(Arguments.of("clear-custom.materials", Map.of("diamond", 60, "DIAMOND", 90)));
        cases.add(Arguments.of("world-times.worlds", Map.of("../escape", 60)));
        cases.add(Arguments.of("excluded-worlds", List.of("")));
        cases.add(Arguments.of("excluded-worlds", List.of("../escape")));
        cases.add(Arguments.of("hologram-format", 123));
        cases.add(Arguments.of("messages.info-total", true));
        cases.add(Arguments.of("messages.custom-response", Map.of("nested", "value")));
        cases.add(Arguments.of("effects.effect-type", "EXPLOSION"));
        cases.add(Arguments.of("effects.particle", "NO_SUCH_PARTICLE"));
        cases.add(Arguments.of("effects.sound", "NO_SUCH_SOUND"));
        for (String path : List.of("effects.volume", "effects.pitch")) {
            for (Object value : List.of(-1, Double.NaN, Double.POSITIVE_INFINITY, "1.0")) {
                cases.add(Arguments.of(path, value));
            }
        }
        cases.add(Arguments.of("effects.volume", 17));
        cases.add(Arguments.of("effects.pitch", 3));
        return cases.build();
    }
}
