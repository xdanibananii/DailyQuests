package pl.dailyquests;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class LegacyTaskPoolDefaultsTest {
    // Exact scalar definition from a7f1d3f and nested definition from 2522da3.
    private static final String HISTORICAL = """
            tasks:
              break_stone:
                name: "&fKamieniarz"
                description: "&7Wykop 64 bloki kamienia"
                type: BREAK
                target: STONE
                amount: 64
                reward-xp: 120
                reward-item: IRON_INGOT
                reward-item-amount: 3
              combo_shepherd:
                name: "&aPasterz"
                description: "&7Zbierz 16 wełen i rozmnoż 4 owce"
                difficulty: MEDIUM
                type: COMBO
                dimension: OVERWORLD
                amount: 2
                reward-xp: 420
                reward-item: WHITE_WOOL
                reward-item-amount: 16
                combo:
                  shear:
                    label: "&fZbierz wełnę"
                    type: SHEAR
                    target: WHITE_WOOL
                    amount: 16
                  breed:
                    label: "&aRozmnoż owce"
                    type: BREED
                    target: SHEEP
                    amount: 4
            """;
    private JavaPlugin plugin;
    private Logger logger;

    @BeforeEach void setUp() {
        plugin = mock(JavaPlugin.class);
        logger = mock(Logger.class);
        when(plugin.getLogger()).thenReturn(logger);
        when(plugin.getResource(LegacyTaskPoolDefaults.RESOURCE)).thenAnswer(ignored -> resource());
    }

    @Test void exactHistoricalScalarAndNestedDefaultsAreRecognized() throws Exception {
        YamlConfiguration pool = historical();

        assertEquals(Set.of("break_stone", "combo_shepherd"),
                LegacyTaskPoolDefaults.recognizedIds(plugin, pool.getConfigurationSection("tasks")));
    }

    @Test void everyCurrentBundledDefinitionMatchesTheGeneratedHistoryResource() throws Exception {
        YamlConfiguration pool = new YamlConfiguration();
        try (var reader = new InputStreamReader(Objects.requireNonNull(
                getClass().getResourceAsStream("/tasks.yml")), StandardCharsets.UTF_8)) { pool.load(reader); }

        assertEquals(pool.getConfigurationSection("tasks").getKeys(false),
                LegacyTaskPoolDefaults.recognizedIds(plugin, pool.getConfigurationSection("tasks")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"amount", "reward-xp", "reward-item-amount"})
    void changedNumbersAreProtectedFromLegacyMigrations(String field) throws Exception {
        YamlConfiguration pool = historical();
        pool.set("tasks.break_stone." + field, 987654321);

        assertEquals(Set.of("combo_shepherd"),
                LegacyTaskPoolDefaults.recognizedIds(plugin, pool.getConfigurationSection("tasks")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"type", "target", "reward-item", "name", "description", "custom-note"})
    void changedOrAdditionalScalarFieldsAreProtected(String field) throws Exception {
        YamlConfiguration pool = historical();
        pool.set("tasks.break_stone." + field, "administrator-owned value");

        assertEquals(Set.of("combo_shepherd"),
                LegacyTaskPoolDefaults.recognizedIds(plugin, pool.getConfigurationSection("tasks")));
    }

    @Test void aChangedComboPartDoesNotMatchTheHistoricalParent() throws Exception {
        YamlConfiguration pool = historical();
        pool.set("tasks.combo_shepherd.combo.shear.amount", 987654321);

        assertEquals(Set.of("break_stone"),
                LegacyTaskPoolDefaults.recognizedIds(plugin, pool.getConfigurationSection("tasks")));
    }

    @Test void customScalarDefinitionsAndUnknownIdsRemainUnrecognized() throws Exception {
        YamlConfiguration pool = historical();
        pool.set("tasks.break_stone", "temporarily disabled by owner");
        pool.createSection("tasks.owner_contract", pool.getConfigurationSection("tasks.combo_shepherd").getValues(true));

        assertEquals(Set.of("combo_shepherd"),
                LegacyTaskPoolDefaults.recognizedIds(plugin, pool.getConfigurationSection("tasks")));
    }

    @Test void evenAnAdditionalEmptySectionProtectsTheCustomDefinition() throws Exception {
        YamlConfiguration pool = historical();
        pool.createSection("tasks.break_stone.owner-options");

        assertEquals(Set.of("combo_shepherd"),
                LegacyTaskPoolDefaults.recognizedIds(plugin, pool.getConfigurationSection("tasks")));
    }

    @Test void missingResourceFailsClosedAndLogs() throws Exception {
        when(plugin.getResource(LegacyTaskPoolDefaults.RESOURCE)).thenReturn(null);

        assertTrue(LegacyTaskPoolDefaults.recognizedIds(plugin, historical().getConfigurationSection("tasks")).isEmpty());

        verify(logger).warning(anyString());
    }

    @Test void malformedResourceFailsClosedForAllDefinitionsAndLogs() throws Exception {
        byte[] malformed = "break_stone=not-a-fingerprint\n".getBytes(StandardCharsets.UTF_8);
        when(plugin.getResource(LegacyTaskPoolDefaults.RESOURCE)).thenAnswer(ignored -> new ByteArrayInputStream(malformed));

        assertTrue(LegacyTaskPoolDefaults.recognizedIds(plugin, historical().getConfigurationSection("tasks")).isEmpty());

        verify(logger).warning(anyString());
    }

    private static YamlConfiguration historical() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(HISTORICAL);
        return yaml;
    }

    private static InputStream resource() {
        return Objects.requireNonNull(LegacyTaskPoolDefaultsTest.class.getResourceAsStream("/" + LegacyTaskPoolDefaults.RESOURCE));
    }
}
