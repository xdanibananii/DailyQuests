package pl.dailyquests;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

class ContractPoolMigrationTest {
    @TempDir Path directory;

    @Test void currentPoolRemainsExactly250ContractsWithUnchangedRewards() throws Exception {
        YamlConfiguration defaults = defaults();
        YamlConfiguration current = parse(defaults.saveToString());
        String before = current.saveToString();

        assertFalse(ContractPoolMigration.merge(current, defaults).changed());

        assertEquals(250, current.getConfigurationSection("contracts").getKeys(false).size());
        assertEquals(before, current.saveToString());
    }

    @Test void restartingNeverResetsCustomizedCurrentScutesOrAncientDebris() throws Exception {
        YamlConfiguration defaults = defaults();
        YamlConfiguration current = parse(defaults.saveToString());
        String scute = idFor(current, "TURTLE_SCUTE");
        String debris = idFor(current, "ANCIENT_DEBRIS");
        current.set("contracts." + scute + ".amount", 3);
        current.set("contracts." + scute + ".reward-stars", 47);
        current.set("contracts." + debris + ".amount", 11);
        current.set("contracts." + debris + ".reward-xp", 1234);
        String before = current.saveToString();

        ContractPoolMigration.merge(current, defaults);
        ContractPoolMigration.merge(current, defaults);

        assertEquals(before, current.saveToString());
        assertEquals(250, current.getConfigurationSection("contracts").getKeys(false).size());
    }

    @Test void customShieldScuteAndNetheriteContractsAreNeverDeletedByMaterial() throws Exception {
        YamlConfiguration current = parse("""
                contracts:
                  custom_shield:
                    item: SHIELD
                    amount: 2
                    reward-stars: 17
                  custom_scute:
                    item: TURTLE_SCUTE
                    amount: 19
                  custom_scrap:
                    item: NETHERITE_SCRAP
                    amount: 5
                """);

        ContractPoolMigration.merge(current, defaults());

        assertEquals(17, current.getInt("contracts.custom_shield.reward-stars"));
        assertEquals(19, current.getInt("contracts.custom_scute.amount"));
        assertEquals(5, current.getInt("contracts.custom_scrap.amount"));
        assertEquals(253, current.getConfigurationSection("contracts").getKeys(false).size());
    }

    @Test void retiresOnlyAnExactHistoricalDefinitionAndPreservesCustomizedLegacyId() throws Exception {
        String retired = """
                contracts:
                  turtle_scutes:
                    name: "&6Żółwie tarcze"
                    description: "&7Płatnerz chce zbadać wytrzymałość żółwich skorup. Potrzebuje łusek."
                    item: TURTLE_SCUTE
                    amount: 8
                    reward-stars: 8
                    reward-xp: 300
                """;
        YamlConfiguration untouched = parse(retired);
        YamlConfiguration customized = parse(retired);
        customized.set("contracts.turtle_scutes.reward-stars", 9);

        assertEquals(1, ContractPoolMigration.merge(untouched, defaults()).retired());
        assertEquals(0, ContractPoolMigration.merge(customized, defaults()).retired());

        assertFalse(untouched.contains("contracts.turtle_scutes"));
        assertEquals(9, customized.getInt("contracts.turtle_scutes.reward-stars"));
    }

    @Test void customFieldsAndCustomDimensionOnLegacyIdsSurvive() throws Exception {
        YamlConfiguration current = parse("""
                contracts:
                  paper_for_librarian:
                    name: "&fPapier do archiwum"
                    description: "&7Bibliotekarz porządkuje stare zapiski i potrzebuje papieru na nowe katalogi."
                    item: PAPER
                    amount: 64
                    reward-stars: 5
                    reward-xp: 190
                    note: configured by owner
                  ender_pearls_for_portal:
                    item: ENDER_PEARL
                    dimension: END
                    amount: 7
                """);

        ContractPoolMigration.merge(current, defaults());

        assertEquals("configured by owner", current.getString("contracts.paper_for_librarian.note"));
        assertEquals("END", current.getString("contracts.ender_pearls_for_portal.dimension"));
        assertEquals(7, current.getInt("contracts.ender_pearls_for_portal.amount"));
    }

    @Test void missingDimensionAndLegacyAliasesAreAddedWithoutReplacingCustomNumbers() throws Exception {
        YamlConfiguration current = parse("""
                contracts:
                  scute:
                    item: SCUTE
                    amount: 19
                    reward-stars: 28
                  chain:
                    item: CHAIN
                    amount: 27
                """);
        YamlConfiguration defaults = parse("""
                contracts:
                  scute:
                    item: TURTLE_SCUTE
                    dimension: OVERWORLD
                    amount: 4
                  chain:
                    item: IRON_CHAIN
                    amount: 8
                """);

        assertEquals(3, ContractPoolMigration.merge(current, defaults).metadataUpdated());

        assertEquals("TURTLE_SCUTE", current.getString("contracts.scute.item"));
        assertEquals("OVERWORLD", current.getString("contracts.scute.dimension"));
        assertEquals(19, current.getInt("contracts.scute.amount"));
        assertEquals(28, current.getInt("contracts.scute.reward-stars"));
        assertEquals("IRON_CHAIN", current.getString("contracts.chain.item"));
        assertEquals(27, current.getInt("contracts.chain.amount"));
        assertFalse(ContractPoolMigration.merge(current, defaults).changed());
    }

    @Test void malformedContractEntryIsNotOverwrittenByMissingMetadataMerge() throws Exception {
        YamlConfiguration current = parse("contracts:\n  custom: leave this for the administrator\n");
        YamlConfiguration defaults = parse("contracts:\n  custom:\n    item: DIAMOND\n    dimension: NETHER\n");

        assertFalse(ContractPoolMigration.merge(current, defaults).changed());

        assertEquals("leave this for the administrator", current.getString("contracts.custom"));
    }

    @Test void invalidSectionShapeDoesNotReplaceTheFileOrCreateABackup() throws Exception {
        Path target = directory.resolve("npc_quests.yml");
        String original = "# owner configuration\ncontracts: temporarily broken\n";
        Files.writeString(target, original);

        assertThrows(IllegalArgumentException.class, () -> ContractPoolMigration.migrate(target, defaults()));

        assertEquals(original, Files.readString(target));
        assertFalse(Files.exists(directory.resolve("npc_quests.pre-safe-merge.yml")));
    }

    @Test void invalidYamlDoesNotOverwriteTheOriginal() throws Exception {
        Path target = directory.resolve("npc_quests.yml");
        String original = "contracts: [broken\n";
        Files.writeString(target, original);

        assertThrows(Exception.class, () -> ContractPoolMigration.migrate(target, defaults()));

        assertEquals(original, Files.readString(target));
        assertFalse(Files.exists(directory.resolve("npc_quests.pre-safe-merge.yml")));
    }

    @Test void fileMigrationBacksUpOriginalAndIsIdempotent() throws Exception {
        Path target = directory.resolve("npc_quests.yml");
        String original = "# keep this original\ncontracts: {}\n";
        Files.writeString(target, original);

        assertEquals(250, ContractPoolMigration.migrate(target, defaults()).added());
        String firstResult = Files.readString(target);
        assertFalse(ContractPoolMigration.migrate(target, defaults()).changed());

        assertEquals(firstResult, Files.readString(target));
        assertEquals(original, Files.readString(directory.resolve("npc_quests.pre-safe-merge.yml")));
        try (var files = Files.list(directory)) { assertEquals(2, files.count()); }
    }

    @Test void exactOldLumberDescriptionUpdatesWithoutChangingCustomContractFields() throws Exception {
        YamlConfiguration defaults = defaults();
        YamlConfiguration current = parse(defaults.saveToString());
        String path = "contracts.lumber_contract.";
        current.set(path + "description", "&7Cieśla naprawia most przy starym trakcie. Zamówił dębowe bale — i to na wczoraj.");
        current.set(path + "name", "&aWłasna dostawa");
        current.set(path + "item", "BIRCH_LOG");
        current.set(path + "amount", 83);
        current.set(path + "reward-stars", 19);
        current.set(path + "reward-xp", 777);
        current.set(path + "custom.note", "Zachowaj ustawienia właściciela");
        String original = current.saveToString();
        Path target = directory.resolve("npc_quests.yml");
        Files.writeString(target, original);
        YamlConfiguration expected = parse(original);
        expected.set(path + "description", "&7Cieśla naprawia most przy starym trakcie. Zamówił dębowe bale i potrzebuje ich natychmiast.");

        ContractPoolMigration.Result result = ContractPoolMigration.migrate(target, defaults);

        assertEquals(0, result.added());
        assertEquals(0, result.retired());
        assertEquals(1, result.metadataUpdated());
        assertEquals(expected.saveToString(), Files.readString(target));
        assertEquals(original, Files.readString(directory.resolve("npc_quests.pre-safe-merge.yml")));
        assertFalse(ContractPoolMigration.migrate(target, defaults).changed());
    }

    @Test void customizedLumberDescriptionAndSameWordingUnderAnotherIdRemainUntouched() throws Exception {
        YamlConfiguration defaults = defaults();
        YamlConfiguration current = parse(defaults.saveToString());
        current.set("contracts.lumber_contract.description", "&eCieśla naprawia most przy starym trakcie. Zamówił dębowe bale — i to na wczoraj.");
        current.set("contracts.custom_delivery.description", "&7Cieśla naprawia most przy starym trakcie. Zamówił dębowe bale — i to na wczoraj.");
        current.set("contracts.custom_delivery.item", "OAK_LOG");
        current.set("contracts.custom_delivery.amount", 91);
        String original = current.saveToString();

        assertFalse(ContractPoolMigration.merge(current, defaults).changed());

        assertEquals(original, current.saveToString());
    }

    private static String idFor(YamlConfiguration yaml, String material) {
        ConfigurationSection contracts = yaml.getConfigurationSection("contracts");
        return contracts.getKeys(false).stream().filter(id -> material.equals(contracts.getString(id + ".item")))
                .findFirst().orElseThrow();
    }

    private static YamlConfiguration parse(String yaml) throws Exception {
        YamlConfiguration result = new YamlConfiguration();
        result.loadFromString(yaml);
        return result;
    }

    private static YamlConfiguration defaults() throws Exception {
        YamlConfiguration result = new YamlConfiguration();
        try (var reader = new InputStreamReader(Objects.requireNonNull(
                ContractPoolMigrationTest.class.getResourceAsStream("/npc_quests.yml")), StandardCharsets.UTF_8)) {
            result.load(reader);
        }
        return result;
    }
}
