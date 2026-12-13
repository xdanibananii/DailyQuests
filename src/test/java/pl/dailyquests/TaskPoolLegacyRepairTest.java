package pl.dailyquests;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class TaskPoolLegacyRepairTest {
    private static final Set<String> RETIRED = Set.of("anvil_repairs", "break_lapis", "kill_magma_cube");

    @Test void repairsOnlyTheTwelveStillDefinedDamagedTasksAndDoesNotRestoreRetiredDefaults() throws Exception {
        YamlConfiguration defaults = resource("tasks.yml");
        YamlConfiguration snapshots = resource("task-pool-v16-broken.yml");
        YamlConfiguration current = damaged(snapshots);
        assertEquals(15, current.getConfigurationSection("tasks").getKeys(false).size());
        assertEquals(12, TaskPoolMigration.repairLegacyV16(current, defaults, snapshots));
        for (String id : snapshots.getConfigurationSection("broken").getKeys(false)) {
            if (RETIRED.contains(id)) {
                assertNull(defaults.getConfigurationSection("tasks." + id));
                assertEquals(fingerprint(damaged(snapshots), id), fingerprint(current, id));
            } else assertEquals(fingerprint(defaults, id), fingerprint(current, id), id);
        }
        assertEquals(0, TaskPoolMigration.repairLegacyV16(current, defaults, snapshots));
    }

    @Test void preservesRewardBoostOnlyForAnExactlyRecognizedV15Variant() throws Exception {
        YamlConfiguration defaults = resource("tasks.yml");
        YamlConfiguration snapshots = resource("task-pool-v16-broken.yml");
        YamlConfiguration current = damaged(snapshots);
        for (String id : current.getConfigurationSection("tasks").getKeys(false)) {
            ConfigurationSection task = current.getConfigurationSection("tasks." + id);
            boost(task);
            ConfigurationSection source = defaults.getConfigurationSection("tasks." + id);
            if (source != null) {
                for (String key : source.getKeys(false)) {
                    if (!task.contains(key)) task.set(key, source.get(key));
                }
                if (Set.of("break_clay", "break_cobweb").contains(id)) {
                    task.set("description", source.getString("description"));
                }
            }
        }
        assertEquals(12, TaskPoolMigration.repairLegacyV16(current, defaults, snapshots));
        assertEquals(350, current.getInt("tasks.walk_1000.reward-xp"));
        assertEquals(10, current.getInt("tasks.walk_1000.reward-item-amount"));
        assertEquals(260, current.getInt("tasks.break_clay.reward-xp"));
        assertEquals(21, current.getInt("tasks.break_clay.reward-item-amount"));
        for (String id : snapshots.getConfigurationSection("broken").getKeys(false)) {
            if (RETIRED.contains(id)) continue;
            ConfigurationSection expected = defaults.getConfigurationSection("tasks." + id);
            boost(expected);
            assertEquals(TaskPoolMigration.fingerprint(expected), fingerprint(current, id), id);
        }
        assertEquals(0, TaskPoolMigration.repairLegacyV16(current, resource("tasks.yml"), snapshots));
    }

    @Test void doesNotChangeHealthyTasksOrBoostTheirRewardsAgain() throws Exception {
        YamlConfiguration current = resource("tasks.yml");
        YamlConfiguration snapshots = resource("task-pool-v16-broken.yml");
        String before = current.saveToString();
        assertEquals(0, TaskPoolMigration.repairLegacyV16(current, resource("tasks.yml"), snapshots));
        assertEquals(before, current.saveToString());
        for (String id : current.getConfigurationSection("tasks").getKeys(false)) {
            if (snapshots.isConfigurationSection("broken." + id)) {
                boost(current.getConfigurationSection("tasks." + id));
            }
        }
        String boostedBefore = current.saveToString();
        assertEquals(0, TaskPoolMigration.repairLegacyV16(current, resource("tasks.yml"), snapshots));
        assertEquals(boostedBefore, current.saveToString());
    }

    @Test void wrongTargetAloneDoesNotAuthorizeOverwritingCustomNamesRewardsAmountsOrFields() throws Exception {
        YamlConfiguration snapshots = resource("task-pool-v16-broken.yml");
        for (String field : Set.of("name", "description", "amount", "reward-xp", "reward-item-amount", "custom-note")) {
            YamlConfiguration current = damaged(snapshots);
            for (String id : current.getConfigurationSection("tasks").getKeys(false)) {
                current.set("tasks." + id + "." + field, field.contains("amount") || field.equals("reward-xp") ? 777 : "CUSTOM");
            }
            String before = current.saveToString();
            assertEquals(0, TaskPoolMigration.repairLegacyV16(current, resource("tasks.yml"), snapshots), field);
            assertEquals(before, current.saveToString(), field);
        }
    }

    @Test void repairDoesNotRecreateAbsentTasksOrReplaceCustomScalarEntries() throws Exception {
        YamlConfiguration current = new YamlConfiguration();
        current.createSection("tasks");
        current.set("tasks.walk_1000", false);
        current.set("tasks.custom_event.name", "Mój event");
        String before = current.saveToString();
        assertEquals(0, TaskPoolMigration.repairLegacyV16(current, resource("tasks.yml"), resource("task-pool-v16-broken.yml")));
        assertEquals(before, current.saveToString());
    }

    @Test void disabledKnownBrokenDefaultIsRepairedWithoutReenablingIt() throws Exception {
        YamlConfiguration snapshots = resource("task-pool-v16-broken.yml");
        YamlConfiguration current = damaged(snapshots);
        current.set("tasks.walk_1000.enabled", false);
        assertEquals(12, TaskPoolMigration.repairLegacyV16(current, resource("tasks.yml"), snapshots));
        assertFalse(current.getBoolean("tasks.walk_1000.enabled", true));
        assertEquals("WALK", current.getString("tasks.walk_1000.type"));
        assertEquals(1000, current.getInt("tasks.walk_1000.amount"));
    }

    private static void boost(ConfigurationSection task) {
        int xp = task.getInt("reward-xp");
        int amount = task.getInt("reward-item-amount");
        task.set("reward-xp", (int) (Math.round(xp * 1.10 / 10.0) * 10));
        task.set("reward-item-amount", Math.max(amount, (int) Math.round(amount * 1.15)));
    }

    private static String fingerprint(YamlConfiguration config, String id) {
        return TaskPoolMigration.fingerprint(config.getConfigurationSection("tasks." + id));
    }

    private static YamlConfiguration damaged(YamlConfiguration snapshots) {
        YamlConfiguration result = new YamlConfiguration();
        ConfigurationSection broken = snapshots.getConfigurationSection("broken");
        for (String id : broken.getKeys(false)) {
            ConfigurationSection versions = broken.getConfigurationSection(id);
            ConfigurationSection task = versions.getConfigurationSection(versions.getKeys(false).iterator().next());
            result.createSection("tasks." + id, task.getValues(false));
        }
        return result;
    }

    private static YamlConfiguration resource(String name) throws Exception {
        YamlConfiguration result = new YamlConfiguration();
        try (var stream = TaskPoolLegacyRepairTest.class.getResourceAsStream("/" + name)) {
            assertNotNull(stream, name);
            result.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
        return result;
    }
}
