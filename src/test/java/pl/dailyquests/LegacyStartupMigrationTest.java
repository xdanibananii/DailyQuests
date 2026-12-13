package pl.dailyquests;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LegacyStartupMigrationTest {
    @Test void firstLegacyMigrationsPreserveCustomDefinitionsAndRetryDoesNotBoostTwice(@TempDir Path directory) throws Exception {
        YamlConfiguration current = new YamlConfiguration();
        current.loadFromString("""
                tasks:
                  end_chorus:
                    name: Mój kontrakt
                    description: Własny cel z łupkiem
                    type: KILL
                    target: SKELETON
                    dimension: THE_END
                    requires-nether: true
                    amount: 7
                    reward-item: DIAMOND
                    reward-xp: 777
                    reward-item-amount: 9
                  nether_walk: false
                  custom_prismarine:
                    type: CRAFT
                    target: PRISMARINE
                    reward-xp: 900
                  combo_shepherd:
                    type: COMBO
                    amount: 1
                    combo:
                      shear:
                        type: BREAK
                        target: WHITE_WOOL
                        amount: 77
                """);
        YamlConfiguration defaults = new YamlConfiguration();
        try (var stream = getClass().getResourceAsStream("/tasks.yml")) {
            defaults.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
        current.createSection("tasks.walk_1000", defaults.getConfigurationSection("tasks.walk_1000").getValues(false));
        Set<String> originalIds = new HashSet<>(current.getConfigurationSection("tasks").getKeys(false));
        Map<String,String> customBefore = Map.of(
                "end_chorus", TaskPoolMigration.fingerprint(current.getConfigurationSection("tasks.end_chorus")),
                "combo_shepherd", TaskPoolMigration.fingerprint(current.getConfigurationSection("tasks.combo_shepherd")),
                "custom_prismarine", TaskPoolMigration.fingerprint(current.getConfigurationSection("tasks.custom_prismarine")));
        Path file = directory.resolve("tasks.yml"); current.save(file.toFile());
        DailyQuestsPlugin plugin = mock(DailyQuestsPlugin.class, CALLS_REAL_METHODS);
        doReturn(directory.toFile()).when(plugin).getDataFolder();
        doReturn(Logger.getAnonymousLogger()).when(plugin).getLogger();
        doAnswer(call -> getClass().getResourceAsStream("/" + call.getArgument(0, String.class))).when(plugin).getResource(anyString());
        Set<String> recognized = LegacyTaskPoolDefaults.recognizedIds(plugin, current.getConfigurationSection("tasks"));
        assertEquals(Set.of("walk_1000"), recognized);

        for (String migration : new String[]{"mergeDefaultTasks", "migrateShepherdCombo", "migrateTaskPoolV15"}) {
            assertTrue(run(plugin, migration, originalIds, recognized));
        }
        YamlConfiguration result = new YamlConfiguration(); result.load(file.toFile());
        for (var entry : customBefore.entrySet())
            assertEquals(entry.getValue(), TaskPoolMigration.fingerprint(result.getConfigurationSection("tasks." + entry.getKey())), entry.getKey());
        assertEquals(false, result.get("tasks.nether_walk"));
        assertEquals(350, result.getInt("tasks.walk_1000.reward-xp"));
        assertTrue(result.getBoolean("dailyquests-migrations.v15"));
        String saved = Files.readString(file);
        assertTrue(run(plugin, "migrateTaskPoolV15", originalIds, recognized));
        assertEquals(saved, Files.readString(file));
        assertTrue(Files.isRegularFile(directory.resolve("tasks.pre-v13.yml")));
        assertTrue(Files.isRegularFile(directory.resolve("tasks.pre-v15.yml")));
    }

    private boolean run(DailyQuestsPlugin plugin, String name, Set<String> original, Set<String> recognized) throws Exception {
        var method = DailyQuestsPlugin.class.getDeclaredMethod(name, Set.class, Set.class);
        method.setAccessible(true);
        return (boolean) method.invoke(plugin, original, recognized);
    }
}
