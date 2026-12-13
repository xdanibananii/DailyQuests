package pl.dailyquests;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class TaskTextMigrationTest {
    @TempDir Path directory;
    private static final String OAK = "tasks.diversity_place_oak_planks";
    private static final String COMBO = "tasks.thematic_combo_overworld_break_oak_log_craft_oak_planks";
    private static final String OLD_DESCRIPTION = "&7Postaw 128 — OAK_PLANKS";
    private static final String NEW_DESCRIPTION = "&7Postaw 128 dębowych desek";
    private static final String EXISTING = """
            # Administrator's existing installation after v18.
            owner-note: zachowaj
            dailyquests-migrations:
              v15: true
            tasks:
              diversity_place_oak_planks:
                name: '&bWłasny warsztat'
                description: '&7Postaw 128 — OAK_PLANKS'
                type: PLACE
                target: OAK_PLANKS
                amount: 128
                reward-xp: 987
                reward-item: DIAMOND
                reward-item-amount: 17
                enabled: false
                owner-options:
                  region: spawn
                  tags: [one, two]
              diversity_smelt_iron_ingot:
                description: '&aWłasny opis — zostaw ten tekst'
                target: IRON_INGOT
                amount: 700
              thematic_combo_overworld_break_oak_log_craft_oak_planks:
                name: '&dMoja stolarnia'
                description: '&7Opis mojego zadania'
                type: COMBO
                amount: 2
                reward-xp: 9999
                combo:
                  first:
                    label: '&7Wydobądź 24 - oak log'
                    type: BREAK
                    target: OAK_LOG
                    amount: 24
                    custom: true
                  second:
                    label: '&aMoja własna etykieta'
                    type: CRAFT
                    target: OAK_PLANKS
                    amount: 48
              custom_event:
                description: '&7Postaw 128 — OAK_PLANKS'
                reward-xp: 12345
            """;

    @Test void upgradesExistingV18InstallationPerFieldWithoutChangingItsSettingsOrDatabase() throws Exception {
        Path file = directory.resolve("tasks.yml");
        Files.writeString(file, EXISTING);
        Files.writeString(directory.resolve("quest-pool-v18.done"), "previous migration");
        byte[] database = {0, 7, 42, -1, 13};
        Files.write(directory.resolve("dailyquests.db"), database);
        Map<String, Object> gameplay = gameplay(yaml(EXISTING));

        assertEquals(2, TaskTextMigration.migrate(directory, resource("tasks.yml"), originals()));

        YamlConfiguration changed = read(file);
        assertEquals(NEW_DESCRIPTION, changed.getString(OAK + ".description"));
        assertEquals("&7Zbierz 24 kłody dębu", changed.getString(COMBO + ".combo.first.label"));
        assertEquals("&bWłasny warsztat", changed.getString(OAK + ".name"));
        assertEquals("&aWłasny opis — zostaw ten tekst", changed.getString("tasks.diversity_smelt_iron_ingot.description"));
        assertEquals("&dMoja stolarnia", changed.getString(COMBO + ".name"));
        assertEquals("&7Opis mojego zadania", changed.getString(COMBO + ".description"));
        assertEquals("&aMoja własna etykieta", changed.getString(COMBO + ".combo.second.label"));
        assertEquals(OLD_DESCRIPTION, changed.getString("tasks.custom_event.description"));
        assertEquals(gameplay, gameplay(changed));
        assertEquals(EXISTING, Files.readString(directory.resolve("tasks.pre-v19.yml")));
        assertEquals("previous migration", Files.readString(directory.resolve("quest-pool-v18.done")));
        assertTrue(Files.isRegularFile(directory.resolve("quest-pool-v19.done")));
        assertArrayEquals(database, Files.readAllBytes(directory.resolve("dailyquests.db")));
    }

    @Test void retryAfterMissingMarkerDoesNotRewriteYamlOrReplaceOriginalBackup() throws Exception {
        Path file = directory.resolve("tasks.yml");
        Files.writeString(file, EXISTING);
        TaskTextMigration.migrate(directory, resource("tasks.yml"), originals());
        String migrated = Files.readString(file);
        assertEquals(0, TaskTextMigration.migrate(directory, resource("tasks.yml"), originals()));
        Files.delete(directory.resolve("quest-pool-v19.done"));

        assertEquals(0, TaskTextMigration.migrate(directory, resource("tasks.yml"), originals()));

        assertEquals(migrated, Files.readString(file));
        assertEquals(EXISTING, Files.readString(directory.resolve("tasks.pre-v19.yml")));
        assertTrue(Files.isRegularFile(directory.resolve("quest-pool-v19.done")));
    }

    @Test void allRecognizedHistoricalTextsMapToTheBundledPolishTextAndOnlyDisplayFieldsChange() throws Exception {
        YamlConfiguration defaults = resource("tasks.yml");
        YamlConfiguration old = yaml(defaults.saveToString());
        YamlConfiguration originals = originals();
        int fields = 0;
        for (var entry : originals.getValues(true).entrySet()) {
            if (entry.getValue() instanceof ConfigurationSection) continue;
            assertTrue(isDisplayPath(entry.getKey()), entry.getKey());
            List<?> candidates = assertInstanceOf(List.class, entry.getValue());
            assertFalse(candidates.isEmpty(), entry.getKey());
            for (Object candidate : candidates) {
                assertInstanceOf(String.class, candidate);
                YamlConfiguration one = new YamlConfiguration();
                one.set(entry.getKey(), candidate);
                assertEquals(1, TaskTextMigration.merge(one, defaults, originals), entry.getKey());
                assertEquals(defaults.getString(entry.getKey()), one.getString(entry.getKey()));
            }
            old.set(entry.getKey(), candidates.getFirst());
            fields++;
        }
        assertTrue(fields >= 399, "Includes every text changed in the shipped pool plus older English labels");
        Map<String, Object> settings = gameplay(old);

        assertEquals(fields, TaskTextMigration.merge(old, defaults, originals));

        assertEquals(settings, gameplay(old));
        assertEquals(defaults.saveToString(), old.saveToString());
        assertEquals(0, TaskTextMigration.merge(old, defaults, originals));
    }

    @Test void matchingIsLiteralAndNeverCreatesMissingFieldsTasksOrComboParts() throws Exception {
        YamlConfiguration current = yaml("""
                tasks:
                  diversity_place_oak_planks: disabled-by-owner
                  diversity_place_bricks:
                    description: '&7Postaw 128 — BRICKS '
                  diversity_place_glass:
                    description: ['&7Postaw 64 — GLASS']
                  diversity_smelt_iron_ingot:
                    description: 123
                  thematic_combo_overworld_break_oak_log_craft_oak_planks:
                    combo: disabled-by-owner
                  thematic_combo_overworld_break_oak_log_craft_oak_fence:
                    combo:
                      first: disabled-by-owner
                  custom:
                    note: keep
                """);
        String before = current.saveToString();

        assertEquals(0, TaskTextMigration.merge(current, resource("tasks.yml"), originals()));

        assertEquals(before, current.saveToString());
    }

    @Test void malformedPoolOrMarkerDoesNotWriteAnything() throws Exception {
        Path file = directory.resolve("tasks.yml");
        for (String invalid : List.of("tasks: [invalid", "tasks: temporarily-disabled")) {
            Files.writeString(file, invalid);
            assertThrows(Exception.class, () -> TaskTextMigration.migrate(directory, resource("tasks.yml"), originals()));
            assertEquals(invalid, Files.readString(file));
            assertFalse(Files.exists(directory.resolve("tasks.pre-v19.yml")));
            assertFalse(Files.exists(directory.resolve("quest-pool-v19.done")));
        }
        Files.writeString(file, EXISTING);
        Files.createDirectory(directory.resolve("quest-pool-v19.done"));

        assertThrows(Exception.class, () -> TaskTextMigration.migrate(directory, resource("tasks.yml"), originals()));

        assertEquals(EXISTING, Files.readString(file));
        assertFalse(Files.exists(directory.resolve("tasks.pre-v19.yml")));
    }

    @Test void malformedMigrationInputIsValidatedBeforeChangingAnyField() throws Exception {
        YamlConfiguration current = yaml(EXISTING);
        YamlConfiguration originals = originals();
        originals.set(OAK + ".amount", List.of(128));
        String before = current.saveToString();

        assertThrows(IllegalArgumentException.class,
                () -> TaskTextMigration.merge(current, resource("tasks.yml"), originals));

        assertEquals(before, current.saveToString());
        YamlConfiguration defaults = resource("tasks.yml");
        defaults.set(OAK + ".description", 128);
        assertThrows(IllegalArgumentException.class,
                () -> TaskTextMigration.merge(current, defaults, originals()));
        assertEquals(before, current.saveToString());
    }

    @Test void failedBackupLeavesCurrentFileAndMarkerUntouched() throws Exception {
        Path file = directory.resolve("tasks.yml");
        Files.writeString(file, EXISTING);
        // A dangling destination link cannot be used as a backup and must not permit replacement.
        Files.createSymbolicLink(directory.resolve("tasks.pre-v19.yml"), directory.resolve("missing-backup"));

        assertThrows(Exception.class, () -> TaskTextMigration.migrate(directory, resource("tasks.yml"), originals()));

        assertEquals(EXISTING, Files.readString(file));
        assertFalse(Files.exists(directory.resolve("quest-pool-v19.done")));
    }

    @Test void pluginEntryPointReportsMissingResourcesAndKeepsExistingInstallation() throws Exception {
        Path file = directory.resolve("tasks.yml");
        Files.writeString(file, EXISTING);
        JavaPlugin plugin = mock(JavaPlugin.class);
        Logger logger = mock(Logger.class);
        when(plugin.getDataFolder()).thenReturn(directory.toFile());
        when(plugin.getLogger()).thenReturn(logger);
        when(plugin.getResource("tasks.yml")).thenAnswer(ignored -> stream("tasks.yml"));

        assertFalse(TaskTextMigration.migrate(plugin));

        assertEquals(EXISTING, Files.readString(file));
        assertFalse(Files.exists(directory.resolve("quest-pool-v19.done")));
        verify(logger).warning(anyString());
        when(plugin.getResource("task-text-v19-originals.yml"))
                .thenAnswer(ignored -> new ByteArrayInputStream("tasks: [broken".getBytes(StandardCharsets.UTF_8)));
        assertFalse(TaskTextMigration.migrate(plugin));
        assertEquals(EXISTING, Files.readString(file));
        when(plugin.getResource("task-text-v19-originals.yml")).thenAnswer(ignored -> stream("task-text-v19-originals.yml"));

        assertTrue(TaskTextMigration.migrate(plugin));

        assertEquals(NEW_DESCRIPTION, read(file).getString(OAK + ".description"));
        assertTrue(Files.isRegularFile(directory.resolve("quest-pool-v19.done")));
    }

    @Test void bundledInstructionsHavePolishCountedTargetsWithoutRawIdsOrDecorativeSeparators() throws Exception {
        YamlConfiguration defaults = resource("tasks.yml");
        Pattern artifact = Pattern.compile("[—–•]| - |\\b[A-Z]{3,}(?:_[A-Z]+)*\\b");
        for (var entry : defaults.getValues(true).entrySet()) {
            if (isDisplayPath(entry.getKey()) && entry.getValue() instanceof String text) {
                assertFalse(artifact.matcher(text).find(), entry.getKey() + ": " + text);
            }
        }
        assertEquals(NEW_DESCRIPTION, defaults.getString(OAK + ".description"));
        assertEquals("&7Wytwórz 16 przekaźników", defaults.getString("tasks.diversity_overworld_craft_repeater.description"));
        assertEquals("&7Odbierz z pieca 32 sztabki żelaza", defaults.getString("tasks.diversity_smelt_iron_ingot.description"));
        assertEquals("&7Zbierz 32 wielkie spadkoliście", defaults.getString("tasks.diversity_overworld_break_big_dripleaf.description"));
        assertEquals("&7Wytwórz 4 wytwarzacze", defaults.getString("tasks.diversity_overworld_craft_crafter.description"));
        assertEquals(547, Objects.requireNonNull(defaults.getConfigurationSection("tasks")).getKeys(false).size());
    }

    private static boolean isDisplayPath(String path) {
        return path.matches("tasks\\.[^.]+\\.(?:name|description|combo\\.[^.]+\\.label)");
    }

    private static Map<String, Object> gameplay(YamlConfiguration yaml) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (var entry : yaml.getValues(true).entrySet()) {
            if (!(entry.getValue() instanceof ConfigurationSection) && !isDisplayPath(entry.getKey())) {
                result.put(entry.getKey(), entry.getValue());
            }
        }
        return result;
    }

    private static YamlConfiguration yaml(String text) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text);
        return yaml;
    }

    private static YamlConfiguration read(Path file) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.load(file.toFile());
        return yaml;
    }

    private static YamlConfiguration originals() throws Exception {
        return resource("task-text-v19-originals.yml");
    }

    private static YamlConfiguration resource(String name) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        try (InputStreamReader reader = new InputStreamReader(stream(name), StandardCharsets.UTF_8)) {
            yaml.load(reader);
        }
        return yaml;
    }

    private static InputStream stream(String name) {
        return Objects.requireNonNull(TaskTextMigrationTest.class.getResourceAsStream("/" + name));
    }
}
