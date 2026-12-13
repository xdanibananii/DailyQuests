package pl.dailyquests;

import org.bukkit.Material;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CrateSystemTest {
    @TempDir Path temp;

    @Test void defaultOddsMigrationPreservesAllYamlListEntriesAndTierTotals() throws Exception {
        YamlConfiguration yaml = defaultRewards();
        List<Map<?, ?>> before = yaml.getMapList("rewards");
        CrateSystem.rebalanceDefaultWeights(yaml);
        YamlConfiguration reloaded = new YamlConfiguration();
        reloaded.loadFromString(yaml.saveToString());
        List<Map<?, ?>> after = reloaded.getMapList("rewards");
        assertEquals(27, after.size());
        Map<String, Integer> totals = new HashMap<>();
        for (int i = 0; i < after.size(); i++) {
            assertEquals(before.get(i).get("material"), after.get(i).get("material"));
            assertEquals(before.get(i).get("amount"), after.get(i).get("amount"));
            assertEquals(before.get(i).get("contents"), after.get(i).get("contents"));
            totals.merge(String.valueOf(after.get(i).get("tier")), ((Number) after.get(i).get("weight")).intValue(), Integer::sum);
        }
        assertEquals(Map.of("COMMON", 6000, "UNCOMMON", 2500, "RARE", 1000, "EPIC", 400, "LEGENDARY", 100), totals);
    }

    @Test void languageMigrationChangesOnlyKnownTextAndKeepsListAndCustomFields() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("""
                rewards:
                  - {material: GOLDEN_APPLE, amount: 1, weight: 99, name: 'Złote jabłka', custom: preserve}
                  - {material: DIAMOND, amount: 2, weight: 7, name: Custom, lore: ['&7Trzy diamenty', 'Własny opis']}
                  - {material: SHULKER_BOX, amount: 1, weight: 3, contents: {DIAMOND: 16}}
                """);
        assertEquals(2, CrateSystem.repairRewardLanguage(yaml));
        List<Map<?, ?>> rows = yaml.getMapList("rewards");
        assertEquals(3, rows.size());
        assertEquals("&7Złote jabłko", rows.get(0).get("name"));
        assertEquals(99, rows.get(0).get("weight"));
        assertEquals("preserve", rows.get(0).get("custom"));
        assertEquals(List.of("&7Dwa diamenty", "Własny opis"), rows.get(1).get("lore"));
        assertEquals(Map.of("DIAMOND", 16), rows.get(2).get("contents"));
        assertEquals(0, CrateSystem.repairRewardLanguage(yaml));
    }

    @Test void languageMigrationDoesNotDropMalformedCustomListEntries() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("rewards:\n - {material: GOLDEN_APPLE, amount: 1, name: 'Złote jabłka'}\n - custom-invalid-entry\n");
        String before = yaml.saveToString();
        assertEquals(0, CrateSystem.repairRewardLanguage(yaml));
        assertEquals(before, yaml.saveToString());
    }

    @Test void syntaxErrorIsReportedWithoutChangingFile() throws Exception {
        Path file = temp.resolve("rewards.yml");
        String original = "rewards: [broken\n";
        Files.writeString(file, original);
        assertThrows(InvalidConfigurationException.class, () -> CrateSystem.readRewardsFile(file.toFile()));
        assertEquals(original, Files.readString(file));
    }

    @Test void invalidCustomRewardsAreNeverReplacedByBundledEconomy() throws Exception {
        Path file = temp.resolve("rewards.yml");
        String original = "# Custom administrator file\nrewards: [broken\n";
        Files.writeString(file, original);
        try (Connection db = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            DailyQuestsPlugin plugin = plugin(db);
            CrateSystem system = new CrateSystem(plugin);
            assertFalse(system.reloadRewards(), "An invalid custom file must not be reported as a successful reload");
            assertEquals(original, Files.readString(file));
            verify(plugin, never()).saveResource(anyString(), anyBoolean());
        }
    }

    @Test void customWeightsAndNonDefaultFieldsSurviveStartup() throws Exception {
        Path file = temp.resolve("rewards.yml");
        String original = "# Custom weights\nrewards:\n - {material: PAPER, amount: 1, weight: 12345, tier: COMMON, name: Custom, other: preserve}\n";
        Files.writeString(file, original);
        try (Connection db = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            DailyQuestsPlugin plugin = plugin(db);
            new CrateSystem(plugin);
            assertEquals(original, Files.readString(file));
            verify(plugin, never()).saveResource(anyString(), anyBoolean());
        }
    }

    @Test void basicCrateKeepsCustomShulkerContentsAndAvoidsAmountOverflow() {
        CrateSystem.Reward original = reward(Material.SHULKER_BOX, Integer.MAX_VALUE);
        original.contents.put("DIAMOND", 16);
        CrateSystem.Reward reduced = CrateSystem.rewardsForCrate(List.of(original), true).getFirst();
        assertEquals(1073741824, reduced.amount);
        assertEquals(Map.of("DIAMOND", 16), reduced.contents);
        assertNotSame(original.contents, reduced.contents);
        assertEquals(Integer.MAX_VALUE, original.amount);
        assertEquals(original.weight, reduced.weight);
    }

    @Test void basicCrateStillExcludesShellsAndHigherTiers() {
        CrateSystem.Reward shell = reward(Material.SHULKER_SHELL, 2);
        CrateSystem.Reward rare = reward(Material.DIAMOND, 16); rare.tier = "RARE";
        CrateSystem.Reward common = reward(Material.IRON_INGOT, 7);
        List<CrateSystem.Reward> basic = CrateSystem.rewardsForCrate(List.of(shell, rare, common), true);
        assertEquals(1, basic.size());
        assertEquals(Material.IRON_INGOT, basic.getFirst().material);
        assertEquals(4, basic.getFirst().amount);
    }

    @Test void inventorySpaceCannotFilterAnUnpaidRandomOutcome() {
        List<String> rewards = List.of("diamond", "iron", "elytra");
        assertFalse(CrateSystem.canFitEveryReward(rewards, "diamond"::equals));
        assertFalse(CrateSystem.canFitEveryReward(rewards, value -> !value.equals("elytra")));
        assertTrue(CrateSystem.canFitEveryReward(rewards, value -> true));
        assertFalse(CrateSystem.canFitEveryReward(List.of(), value -> true));
    }

    @Test void serializedPurchasePreservesContentsEnchantmentsAndDisplayText() throws Exception {
        CrateSystem.Reward reward = reward(Material.SHULKER_BOX, 1);
        reward.name = "§6Skarbiec użytkownika"; reward.contents.put("DIAMOND", 16);
        reward.enchants = Map.of("unbreaking", 3); reward.lore = List.of("§7Własny opis");
        YamlConfiguration snapshot = new YamlConfiguration();
        snapshot.loadFromString(CrateSystem.serializeReward(reward));
        assertEquals("SHULKER_BOX", snapshot.getString("material"));
        assertEquals(reward.name, snapshot.getString("name"));
        assertEquals(16, snapshot.getInt("contents.DIAMOND"));
        assertEquals(3, snapshot.getInt("enchants.unbreaking"));
        assertEquals(reward.lore, snapshot.getStringList("lore"));
        assertEquals(7, snapshot.getInt("weight"));
    }

    @Test void awardStarsCapsBalanceInsteadOfIntegerOverflow() throws Exception {
        Files.writeString(temp.resolve("rewards.yml"), "rewards: []\n");
        try (Connection db = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            CrateSystem system = new CrateSystem(plugin(db));
            UUID uuid = UUID.randomUUID();
            assertTrue(system.modifyStars(uuid, "ustaw", Integer.MAX_VALUE - 1));
            assertTrue(system.creditStars(uuid, 10));
            assertEquals(Integer.MAX_VALUE, system.getStars(uuid));
        }
    }

    @Test void previouslyOverflowedSqlBalanceIsReadWithoutWrappingNegative() throws Exception {
        Files.writeString(temp.resolve("rewards.yml"), "rewards: []\n");
        try (Connection db = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            CrateSystem system = new CrateSystem(plugin(db));
            UUID uuid = UUID.randomUUID();
            try (PreparedStatement statement = db.prepareStatement("INSERT INTO dq_wallet VALUES(?,2147483650)")) {
                statement.setString(1, uuid.toString()); statement.executeUpdate();
            }
            assertEquals(Integer.MAX_VALUE, system.getStars(uuid));
            try (Statement query = db.createStatement(); ResultSet result = query.executeQuery("SELECT stars FROM dq_wallet")) {
                assertTrue(result.next()); assertEquals(2147483650L, result.getLong(1), "Reading does not rewrite a player's stored balance");
            }
        }
    }

    private DailyQuestsPlugin plugin(Connection db) {
        DailyQuestsPlugin plugin = mock(DailyQuestsPlugin.class);
        when(plugin.getDataFolder()).thenReturn(temp.toFile());
        when(plugin.database()).thenReturn(db);
        when(plugin.getLogger()).thenReturn(Logger.getLogger("crate-config-test"));
        return plugin;
    }
    private static CrateSystem.Reward reward(Material material, int amount) {
        CrateSystem.Reward reward = new CrateSystem.Reward();
        reward.material = material; reward.amount = amount; reward.weight = 7; reward.tier = "COMMON";
        reward.name = "Custom"; reward.lore = List.of(); reward.enchants = Map.of();
        return reward;
    }
    private static YamlConfiguration defaultRewards() throws Exception {
        try (InputStream input = CrateSystemTest.class.getResourceAsStream("/rewards.yml")) {
            assertNotNull(input);
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(new String(input.readAllBytes(), StandardCharsets.UTF_8));
            return yaml;
        }
    }
}
