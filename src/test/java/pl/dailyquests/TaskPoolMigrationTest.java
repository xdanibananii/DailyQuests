package pl.dailyquests;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class TaskPoolMigrationTest {
    @TempDir Path directory;

    private static final String ORIGINAL = """
            tasks:
              thematic_combo_overworld_break_oak_log_craft_oak_planks:
                name: '&dLeśny warsztat'
                description: '&7Wykonaj oba powiązane cele'
                difficulty: HARD
                type: COMBO
                dimension: OVERWORLD
                amount: 2
                reward-xp: 650
                reward-item: EMERALD
                reward-item-amount: 3
                combo:
                  first:
                    label: '&7Wydobądź 24 - oak log'
                    type: BREAK
                    target: OAK_LOG
                    amount: 24
                  second:
                    label: '&7Wytwórz 48 - oak planks'
                    type: CRAFT
                    target: OAK_PLANKS
                    amount: 48
            """;
    private static final String OAK = "thematic_combo_overworld_break_oak_log_craft_oak_planks";

    @Test void updatesOnlyAnExactShippedDefinitionAndPreservesCustomTasks() throws Exception {
        YamlConfiguration defaults = defaults();
        Properties fingerprints = fingerprints();
        YamlConfiguration old = yaml(ORIGINAL);
        assertEquals(fingerprints.getProperty(OAK), TaskPoolMigration.fingerprint(old.getConfigurationSection("tasks." + OAK)));
        old.set("custom-top-level", "keep me");
        old.set("tasks.server_event.name", "Własny event");
        old.set("tasks.server_event.reward-xp", 999);
        var result = TaskPoolMigration.merge(old, defaults, fingerprints);
        assertEquals(546, result.added());
        assertEquals(1, result.updated());
        assertEquals(defaults.getString("tasks." + OAK + ".name"), old.getString("tasks." + OAK + ".name"));
        assertEquals(24, old.getInt("tasks." + OAK + ".combo.first.amount"));
        assertEquals(48, old.getInt("tasks." + OAK + ".combo.second.amount"));
        assertEquals("keep me", old.getString("custom-top-level"));
        assertEquals(999, old.getInt("tasks.server_event.reward-xp"));

        YamlConfiguration custom = yaml(ORIGINAL);
        custom.set("tasks." + OAK + ".reward-xp", 999);
        TaskPoolMigration.merge(custom, defaults, fingerprints);
        assertEquals(999, custom.getInt("tasks." + OAK + ".reward-xp"));
        assertEquals("&dLeśny warsztat", custom.getString("tasks." + OAK + ".name"));
        assertFalse(custom.contains("tasks." + OAK + ".category"));
    }

    @Test void customObjectivesOrAdditionalFieldsPreventDefaultReplacement() throws Exception {
        for (String field : List.of("combo.first.amount", "combo.first.target", "name", "custom-note")) {
            YamlConfiguration custom = yaml(ORIGINAL);
            Object value = field.endsWith("amount") ? 5 : "CUSTOM";
            custom.set("tasks." + OAK + "." + field, value);
            TaskPoolMigration.merge(custom, defaults(), fingerprints());
            assertEquals(value, custom.get("tasks." + OAK + "." + field));
            assertEquals(650, custom.getInt("tasks." + OAK + ".reward-xp"));
        }
    }

    @Test void backsUpOriginalAndCanBeRetriedWithoutRepeatedChanges() throws Exception {
        Path file = directory.resolve("tasks.yml");
        Files.writeString(file, ORIGINAL);
        TaskPoolMigration.migrate(directory, defaults(), fingerprints());
        assertEquals(ORIGINAL, Files.readString(directory.resolve("tasks.pre-v18.yml")));
        assertTrue(Files.isRegularFile(directory.resolve("quest-pool-v18.done")));
        String migrated = Files.readString(file);
        assertEquals(new TaskPoolMigration.Result(0, 0), TaskPoolMigration.migrate(directory, defaults(), fingerprints()));
        assertEquals(migrated, Files.readString(file));
        Files.delete(directory.resolve("quest-pool-v18.done"));
        assertEquals(new TaskPoolMigration.Result(0, 0), TaskPoolMigration.migrate(directory, defaults(), fingerprints()));
        assertEquals(migrated, Files.readString(file));
        assertEquals(ORIGINAL, Files.readString(directory.resolve("tasks.pre-v18.yml")));
    }

    @Test void doesNotOverwriteMalformedOrWronglyShapedYaml() throws Exception {
        for (String text : List.of("tasks: [invalid", "tasks: deliberately-disabled")) {
            Files.writeString(directory.resolve("tasks.yml"), text);
            assertThrows(Exception.class, () -> TaskPoolMigration.migrate(directory, defaults(), fingerprints()));
            assertEquals(text, Files.readString(directory.resolve("tasks.yml")));
            assertFalse(Files.exists(directory.resolve("quest-pool-v18.done")));
            assertFalse(Files.exists(directory.resolve("tasks.pre-v18.yml")));
        }
    }

    @Test void preservesCustomScalarAndOnlyRenamesTheExactLegacyReward() throws Exception {
        YamlConfiguration custom = yaml("""
                tasks:
                  break_stone: false
                  custom_turtle:
                    type: KILL
                    target: TURTLE
                    amount: 2
                    reward-item: SCUTE
                    reward-item-amount: 17
                  custom_reward:
                    reward-item: ARMADILLO_SCUTE
                  custom_chain:
                    type: CRAFT
                    target: CHAIN
                    amount: 17
                    reward-item: CHAIN
                    reward-item-amount: 3
                  custom_combo:
                    type: COMBO
                    combo:
                      first:
                        type: CRAFT
                        target: CHAIN
                        amount: 5
                      second:
                        type: CRAFT
                        target: COPPER_CHAIN
                        amount: 3
                """);
        TaskPoolMigration.merge(custom, defaults(), fingerprints());
        assertFalse(custom.getBoolean("tasks.break_stone"));
        assertFalse(custom.isConfigurationSection("tasks.break_stone"));
        assertEquals("TURTLE_SCUTE", custom.getString("tasks.custom_turtle.reward-item"));
        assertEquals(17, custom.getInt("tasks.custom_turtle.reward-item-amount"));
        assertEquals("ARMADILLO_SCUTE", custom.getString("tasks.custom_reward.reward-item"));
        assertEquals("IRON_CHAIN", custom.getString("tasks.custom_chain.target"));
        assertEquals("IRON_CHAIN", custom.getString("tasks.custom_chain.reward-item"));
        assertEquals(17, custom.getInt("tasks.custom_chain.amount"));
        assertEquals(3, custom.getInt("tasks.custom_chain.reward-item-amount"));
        assertEquals("IRON_CHAIN", custom.getString("tasks.custom_combo.combo.first.target"));
        assertEquals(5, custom.getInt("tasks.custom_combo.combo.first.amount"));
        assertEquals("COPPER_CHAIN", custom.getString("tasks.custom_combo.combo.second.target"));
    }

    @Test void bundledPoolKeepsExcludedTasksOutOfNewAssignmentsAndDiversifiesCombos() throws Exception {
        ConfigurationSection tasks = defaults().getConfigurationSection("tasks");
        assertNotNull(tasks);
        assertEquals(547, tasks.getKeys(false).size());
        int disabled = 0;
        int end = 0;
        Set<String> newCategories = new HashSet<>();
        Set<String> oldObjectives = new HashSet<>();
        for (String id : tasks.getKeys(false)) {
            ConfigurationSection task = tasks.getConfigurationSection(id);
            assertNotNull(task, id);
            if (!task.getBoolean("enabled", true)) disabled++;
            if (task.getString("dimension", "OVERWORLD").equals("THE_END")) end++;
            if (!id.startsWith("journey_combo_")) oldObjectives.add(objective(task));
        }
        assertEquals(3, disabled);
        assertEquals(52, end);
        assertFalse(tasks.getBoolean("diversity_overworld_break_prismarine.enabled", true));
        assertFalse(tasks.getBoolean("diversity_overworld_break_dark_prismarine.enabled", true));
        assertFalse(tasks.getBoolean("diversity_overworld_craft_deepslate_tiles.enabled", true));
        int added = 0;
        for (String id : tasks.getKeys(false)) {
            if (!id.startsWith("journey_combo_")) continue;
            ConfigurationSection task = tasks.getConfigurationSection(id);
            assertTrue(oldObjectives.add(objective(task)), "Repeated objective: " + id);
            newCategories.add(task.getString("category"));
            added++;
        }
        assertEquals(20, added);
        assertEquals(Set.of("farm", "food", "travel", "workshop", "building", "activities", "combat"), newCategories);
    }

    @Test void legacyRewardBoostCannotRepeatAfterExternalMarkerWriteFails() throws Exception {
        YamlConfiguration current = yaml(ORIGINAL);
        ConfigurationSection defaults = defaults().getConfigurationSection("tasks");
        Path file = directory.resolve("tasks.yml");
        current.save(file.toFile());
        TaskPoolMigration.applyLegacyV15BoostOnce(current, defaults, Set.of(OAK));
        TaskPoolMigration.saveWithBackup(directory, current, "v15");
        int xp = current.getInt("tasks." + OAK + ".reward-xp");
        int items = current.getInt("tasks." + OAK + ".reward-item-amount");
        // Simulate the process stopping before quest-pool-v15.done is created.
        YamlConfiguration reloaded = new YamlConfiguration();
        reloaded.load(file.toFile());
        TaskPoolMigration.applyLegacyV15BoostOnce(reloaded, defaults, Set.of(OAK));
        assertEquals(xp, reloaded.getInt("tasks." + OAK + ".reward-xp"));
        assertEquals(items, reloaded.getInt("tasks." + OAK + ".reward-item-amount"));
        assertTrue(reloaded.getBoolean("dailyquests-migrations.v15"));
        assertEquals(650, YamlConfiguration.loadConfiguration(directory.resolve("tasks.pre-v15.yml").toFile()).getInt("tasks." + OAK + ".reward-xp"));
    }

    @Test void failedLegacyBackupCannotReplaceOriginalOrPersistMigrationFlag() throws Exception {
        Path file = directory.resolve("tasks.yml");
        Files.writeString(file, ORIGINAL);
        // A broken symlink prevents creating the required backup, even when running as root.
        Files.createSymbolicLink(directory.resolve("tasks.pre-v15.yml"), directory.resolve("missing-directory/backup.yml"));
        YamlConfiguration current = yaml(ORIGINAL);
        TaskPoolMigration.applyLegacyV15BoostOnce(current, defaults().getConfigurationSection("tasks"), Set.of(OAK));
        assertThrows(java.io.IOException.class, () -> TaskPoolMigration.saveWithBackup(directory, current, "v15"));
        assertEquals(ORIGINAL, Files.readString(file));
        assertFalse(yaml(Files.readString(file)).getBoolean("dailyquests-migrations.v15"));
    }

    @Test void bundledPoolUsesExistingMaterialsAndSupportedObjectiveTypes() throws Exception {
        ConfigurationSection tasks = defaults().getConfigurationSection("tasks");
        Set<String> types = Set.of("BREAK", "KILL", "CRAFT", "SMELT", "FISH", "WALK", "SWIM", "EAT", "ENCHANT", "BREED",
                "TRADE", "ANVIL", "RIDE", "SHEAR", "SLEEP", "PLACE", "PLANT", "BOAT", "GLIDE", "BIOME", "BREW", "BRUSH", "MUSIC", "COMBO");
        for (String id : tasks.getKeys(false)) {
            ConfigurationSection task = tasks.getConfigurationSection(id);
            assertTrue(Set.of("EASY", "MEDIUM", "HARD").contains(task.getString("difficulty")), id);
            assertTrue(Set.of("OVERWORLD", "NETHER", "THE_END").contains(task.getString("dimension", "OVERWORLD")), id);
            String reward = task.getString("reward-item", "AIR");
            assertNotNull(Material.getMaterial(reward), id + " reward: " + reward);
            assertObjective(task, types, id);
            ConfigurationSection parts = task.getConfigurationSection("combo");
            if (parts != null) {
                assertEquals(parts.getKeys(false).size(), task.getInt("amount"), id);
                for (String key : parts.getKeys(false)) assertObjective(parts.getConfigurationSection(key), types, id + "." + key);
            }
        }
    }

    private static void assertObjective(ConfigurationSection task, Set<String> types, String id) {
        String type = task.getString("type");
        assertTrue(types.contains(type), id + " type: " + type);
        assertTrue(task.getInt("amount") > 0, id);
        String target = task.getString("target", "ANY");
        if (target.equals("ANY") || type.equals("COMBO")) return;
        if (Set.of("KILL", "BREED", "RIDE").contains(type)) assertDoesNotThrow(() -> EntityType.valueOf(target), id);
        else assertNotNull(Material.getMaterial(target), id + " target: " + target);
    }

    private static String objective(ConfigurationSection task) {
        List<String> parts = new ArrayList<>();
        ConfigurationSection combo = task.getConfigurationSection("combo");
        if (combo != null) {
            for (String id : combo.getKeys(false)) parts.add(combo.getString(id + ".type") + ":" + combo.getString(id + ".target"));
        } else parts.add(task.getString("type") + ":" + task.getString("target", "ANY"));
        parts.sort(String::compareTo);
        return task.getString("dimension", "OVERWORLD") + ":" + String.join("|", parts);
    }

    private static YamlConfiguration yaml(String text) throws Exception {
        YamlConfiguration result = new YamlConfiguration();
        result.loadFromString(text);
        return result;
    }

    private static YamlConfiguration defaults() throws Exception {
        YamlConfiguration result = new YamlConfiguration();
        try (var stream = TaskPoolMigrationTest.class.getResourceAsStream("/tasks.yml")) {
            assertNotNull(stream);
            result.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
        return result;
    }

    private static Properties fingerprints() throws Exception {
        Properties result = new Properties();
        try (var stream = TaskPoolMigrationTest.class.getResourceAsStream("/task-pool-v18-fingerprints.properties")) {
            assertNotNull(stream);
            result.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
        return result;
    }
}
