package pl.dailyquests;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;

/** Preserves administrator definitions while adding new contracts and retiring known old defaults. */
final class ContractPoolMigration {
    private static final String OLD_LUMBER_DESCRIPTION =
            "&7Cieśla naprawia most przy starym trakcie. Zamówił dębowe bale — i to na wczoraj.";
    private static final String LUMBER_DESCRIPTION =
            "&7Cieśla naprawia most przy starym trakcie. Zamówił dębowe bale i potrzebuje ich natychmiast.";
    // Complete definitions shipped before removals in a7cb5b1 and 498d0c1, including older aliases/dimensions.
    // Fingerprints include all scalar fields, so a custom amount, name, reward or extra field prevents removal.
    private static final Map<String, Set<String>> RETIRED_DEFAULTS = Map.ofEntries(
            Map.entry("turtle_scutes", Set.of("bb821144feaa181796e932a72c787e705764350dd5960d2bdca178bc1ea8dff0", "54682518ac11334f636237f4327c4d4bcddeb7e24fa8e2897e39702cb66d93bb")),
            Map.entry("leather_for_saddler", Set.of("b7a23b855e003474c20b9537e9b10e7f1eef3d853a1d46d5aa307544d84b143f")),
            Map.entry("fish_for_cook", Set.of("627eddcdd159268b7e7276847504a279c22514456e9aacfe920917f82cb80a2a")),
            Map.entry("ender_pearls_for_portal", Set.of("92d7a9974d81bbae75dcf4d1659f4e493e71587d120f251cdcf2943c762b1423", "aab25052ac9b370d18c5279bb57e105dc62659477640de4510a83d231f4a4bf8", "8b9a18233f29e72caf6cd2771d3f526a82e5b500bddf7ad7f1c524737cd45ad6")),
            Map.entry("gold_for_jeweler", Set.of("4e347c34ae5b60c8eb9f401616df9cc3e4c6e96885cbc0778f93032da2d09fb1")),
            Map.entry("paper_for_librarian", Set.of("9ec666bf4a21a60d3bd53acb006bb58e3a991c392cadb9120e0de4fe90ffccd4")),
            Map.entry("nautilus_shells_for_captain", Set.of("38cfd93d1e31505752fc1d2109cfc546de4f571bfa0acc0b6d0a7123b3ac7532")),
            Map.entry("ancient_debris_for_smith", Set.of("a37e418d69dc32bd62585f55aa7d883d4f6e21cd101b8aa59bd4be1b2c256f0c", "c31703995f25f3c021ed82e4c84a9927d5ea2ea0dcb9d50e9caf4da49301ea37")),
            Map.entry("netherite_scrap_for_master", Set.of("729393cd58db2f5a7a86ca4f435b8cc12ba74610a86d451036ee08456884e54d", "f18ccac4ba4f864100bb66c2ade4b496123a7d446b0b3304c65e1a0b78c5a409"))
    );

    private ContractPoolMigration() { }

    static Result migrate(Path target, YamlConfiguration defaults) throws Exception {
        YamlConfiguration current = new YamlConfiguration();
        current.load(target.toFile());
        Result result = merge(current, defaults);
        if (result.changed()) saveWithBackup(target, current);
        return result;
    }

    static Result merge(YamlConfiguration current, YamlConfiguration defaults) {
        ConfigurationSection existing = current.getConfigurationSection("contracts");
        ConfigurationSection shipped = defaults.getConfigurationSection("contracts");
        if (existing == null || shipped == null || shipped.getKeys(false).isEmpty())
            throw new IllegalArgumentException("Brak poprawnej sekcji contracts; nie nadpisano konfiguracji");
        int added = 0, metadataUpdated = 0, retired = 0;
        for (String id : new ArrayList<>(existing.getKeys(false))) {
            ConfigurationSection definition = existing.getConfigurationSection(id);
            Set<String> fingerprints = RETIRED_DEFAULTS.get(id);
            if (!shipped.contains(id) && definition != null && fingerprints != null
                    && fingerprints.contains(TaskPoolMigration.fingerprint(definition))) {
                existing.set(id, null);
                retired++;
            }
        }
        for (String id : shipped.getKeys(false)) {
            ConfigurationSection source = shipped.getConfigurationSection(id);
            if (source == null) continue;
            if (!existing.contains(id)) {
                existing.createSection(id, source.getValues(true));
                added++;
            } else {
                ConfigurationSection destination = existing.getConfigurationSection(id);
                if (destination != null && source.contains("dimension") && !destination.isSet("dimension")) {
                    destination.set("dimension", source.getString("dimension"));
                    metadataUpdated++;
                }
            }
        }
        for (String id : existing.getKeys(false)) {
            ConfigurationSection definition = existing.getConfigurationSection(id);
            if (definition == null) continue;
            if ("lumber_contract".equals(id)
                    && OLD_LUMBER_DESCRIPTION.equals(definition.getString("description"))) {
                definition.set("description", LUMBER_DESCRIPTION);
                metadataUpdated++;
            }
            String item = definition.getString("item", "");
            if ("SCUTE".equalsIgnoreCase(item)) {
                definition.set("item", "TURTLE_SCUTE");
                metadataUpdated++;
            } else if ("CHAIN".equalsIgnoreCase(item)) {
                definition.set("item", "IRON_CHAIN");
                metadataUpdated++;
            }
        }
        return new Result(added, metadataUpdated, retired);
    }

    private static void saveWithBackup(Path target, YamlConfiguration current) throws IOException {
        Path directory = target.toAbsolutePath().getParent();
        Path backup = directory.resolve("npc_quests.pre-safe-merge.yml");
        if (!Files.exists(backup)) Files.copy(target, backup);
        Path temporary = Files.createTempFile(directory, "npc-quests-", ".tmp");
        try {
            Files.writeString(temporary, current.saveToString(), StandardCharsets.UTF_8);
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    record Result(int added, int metadataUpdated, int retired) {
        boolean changed() { return added > 0 || metadataUpdated > 0 || retired > 0; }
    }
}
