package pl.dailyquests;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;

/** Adds the diversity pool without replacing custom tasks or touching player data. */
final class TaskPoolMigration {
    private static final String MARKER = "quest-pool-v18.done";
    private static final String FINGERPRINTS = "task-pool-v18-fingerprints.properties";
    private static final String BROKEN_V16 = "task-pool-v16-broken.yml";

    private TaskPoolMigration() { }

    /** v16 used to replace every listed ID, including administrator-customized healthy tasks. */
    static boolean repairLegacyV16(JavaPlugin plugin) {
        Path directory = plugin.getDataFolder().toPath();
        Path poolFile = directory.resolve("tasks.yml");
        try (InputStream defaultsStream = plugin.getResource("tasks.yml");
             InputStream brokenStream = plugin.getResource(BROKEN_V16)) {
            if (defaultsStream == null || brokenStream == null) {
                throw new IOException("Brak zasobów bezpiecznej naprawy v16 w pliku JAR");
            }
            YamlConfiguration defaults = new YamlConfiguration();
            defaults.load(new InputStreamReader(defaultsStream, StandardCharsets.UTF_8));
            YamlConfiguration broken = new YamlConfiguration();
            broken.load(new InputStreamReader(brokenStream, StandardCharsets.UTF_8));
            YamlConfiguration current = new YamlConfiguration();
            current.load(poolFile.toFile());
            int repaired = repairLegacyV16(current, defaults, broken);
            if (repaired > 0) saveWithBackup(directory, current, "v16");
            plugin.getLogger().info("Bezpieczna migracja v16: naprawiono " + repaired
                    + " rozpoznanych uszkodzonych definicji; własne i poprawne zadania pozostawiono bez zmian.");
            return true;
        } catch (Exception ex) {
            plugin.getLogger().warning("Nie zakończono bezpiecznej naprawy v16: " + ex.getMessage());
            return false;
        }
    }

    static int repairLegacyV16(YamlConfiguration current, YamlConfiguration defaults, YamlConfiguration broken) {
        ConfigurationSection existingTasks = current.getConfigurationSection("tasks");
        ConfigurationSection defaultTasks = defaults.getConfigurationSection("tasks");
        ConfigurationSection damagedTasks = broken.getConfigurationSection("broken");
        if (existingTasks == null || defaultTasks == null || damagedTasks == null) {
            throw new IllegalArgumentException("Brak sekcji wymaganych do bezpiecznej naprawy v16");
        }
        int repaired = 0;
        for (String id : damagedTasks.getKeys(false)) {
            ConfigurationSection destination = existingTasks.getConfigurationSection(id);
            ConfigurationSection source = defaultTasks.getConfigurationSection(id);
            ConfigurationSection snapshots = damagedTasks.getConfigurationSection(id);
            // Removed defaults and missing/custom scalar entries are never recreated by a repair.
            if (destination == null || source == null || snapshots == null) continue;
            Boolean boosted = recognizedV16Variant(id, destination, source, snapshots);
            if (boosted == null) continue;
            Boolean enabled = destination.contains("enabled") ? destination.getBoolean("enabled") : null;
            existingTasks.set(id, null);
            ConfigurationSection replacement = existingTasks.createSection(id);
            copy(source, replacement);
            if (boosted) applyV15RewardBoost(replacement);
            if (enabled != null) replacement.set("enabled", enabled);
            repaired++;
        }
        return repaired;
    }

    private static Boolean recognizedV16Variant(String id, ConfigurationSection current,
                                                ConfigurationSection defaults, ConfigurationSection snapshots) {
        String actual = fingerprint(current);
        for (String version : snapshots.getKeys(false)) {
            ConfigurationSection snapshot = snapshots.getConfigurationSection(version);
            if (snapshot == null) continue;
            // Historical v15 merged missing default fields, refreshed these two descriptions and
            // increased rewards. Compare complete definitions for every observed migration state;
            // matching a wrong target alone must never be enough to overwrite custom settings.
            for (boolean mergeMissingFields : new boolean[]{false, true}) {
                for (boolean refreshDescription : new boolean[]{false, true}) {
                    for (boolean boosted : new boolean[]{false, true}) {
                        ConfigurationSection candidate = new YamlConfiguration().createSection("task");
                        copy(snapshot, candidate);
                        if (mergeMissingFields) {
                            for (String key : defaults.getKeys(false)) {
                                if (!candidate.contains(key)) candidate.set(key, defaults.get(key));
                            }
                        }
                        if (refreshDescription && Set.of("break_clay", "break_cobweb").contains(id)) {
                            candidate.set("description", defaults.getString("description"));
                        }
                        if (boosted) applyV15RewardBoost(candidate);
                        if (actual.equals(fingerprint(candidate))) return boosted;
                        // Legacy cleanup now keeps old assignments by disabling their definitions.
                        // Repair the recognized broken fields while preserving this explicit choice.
                        candidate.set("enabled", false);
                        if (actual.equals(fingerprint(candidate))) return boosted;
                    }
                }
            }
        }
        return null;
    }

    private static void applyV15RewardBoost(ConfigurationSection task) {
        if (task.contains("reward-xp")) {
            int xp = Math.max(0, task.getInt("reward-xp"));
            task.set("reward-xp", (int) (Math.round((xp * 1.10) / 10.0) * 10));
        }
        if (task.contains("reward-item-amount")) {
            int amount = Math.max(1, task.getInt("reward-item-amount"));
            task.set("reward-item-amount", Math.max(amount, (int) Math.round(amount * 1.15)));
        }
    }

    /** The flag is saved in the same YAML replacement as the rewards, so a failed .done write is safe. */
    static void applyLegacyV15BoostOnce(YamlConfiguration current, ConfigurationSection defaults, Set<String> existingIds) {
        if (current.getBoolean("dailyquests-migrations.v15", false)) return;
        ConfigurationSection tasks = current.getConfigurationSection("tasks");
        if (tasks == null || defaults == null) throw new IllegalArgumentException("Brak puli dla migracji v15");
        for (String id : existingIds) {
            ConfigurationSection task = tasks.getConfigurationSection(id);
            if (task != null && defaults.isConfigurationSection(id)) applyV15RewardBoost(task);
        }
        current.set("dailyquests-migrations.v15", true);
    }

    static boolean migrate(JavaPlugin plugin) {
        Path directory = plugin.getDataFolder().toPath();
        Path marker = directory.resolve(MARKER);
        if (Files.exists(marker)) return true;
        try (InputStream defaultsStream = plugin.getResource("tasks.yml");
             InputStream fingerprintsStream = plugin.getResource(FINGERPRINTS)) {
            if (defaultsStream == null || fingerprintsStream == null) {
                throw new IOException("Brak zasobów migracji puli v18 w pliku JAR");
            }
            YamlConfiguration defaults = new YamlConfiguration();
            defaults.load(new InputStreamReader(defaultsStream, StandardCharsets.UTF_8));
            Properties fingerprints = new Properties();
            fingerprints.load(new InputStreamReader(fingerprintsStream, StandardCharsets.UTF_8));
            Result result = migrate(directory, defaults, fingerprints);
            plugin.getLogger().info("Pula v18: dodano " + result.added()
                    + " zadań, zaktualizowano " + result.updated()
                    + " niezmodyfikowanych definicji domyślnych.");
            return true;
        } catch (Exception ex) {
            plugin.getLogger().warning("Migracja puli v18 nie została zakończona: " + ex.getMessage()
                    + ". Migracja zostanie ponowiona przy kolejnym starcie; przed zapisem tworzona jest kopia tasks.pre-v18.yml.");
            return false;
        }
    }

    // Kept independent of a running server so migration, retries and custom-file safety can be tested.
    static Result migrate(Path directory, YamlConfiguration defaults, Properties fingerprints) throws Exception {
        Files.createDirectories(directory);
        Path marker = directory.resolve(MARKER);
        if (Files.exists(marker)) return new Result(0, 0);
        Path poolFile = directory.resolve("tasks.yml");
        YamlConfiguration current = new YamlConfiguration();
        // loadConfiguration silently returns an empty config on invalid YAML; never use it for migrations.
        if (Files.exists(poolFile)) current.load(poolFile.toFile());
        else current.createSection("tasks");
        Result result = merge(current, defaults, fingerprints);
        saveWithBackup(directory, current, "v18");
        // A failed save never writes the marker. Retrying after a marker-write failure is idempotent.
        Files.createFile(marker);
        return result;
    }

    static void saveWithBackup(Path directory, YamlConfiguration current, String version) throws IOException {
        Path poolFile = directory.resolve("tasks.yml");
        if (Files.exists(poolFile)) {
            Path backup = directory.resolve("tasks.pre-" + version + ".yml");
            if (!Files.exists(backup)) Files.copy(poolFile, backup);
        }
        Path temporary = Files.createTempFile(directory, "tasks-" + version + "-", ".tmp");
        try {
            Files.writeString(temporary, current.saveToString(), StandardCharsets.UTF_8);
            try {
                Files.move(temporary, poolFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temporary, poolFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static Result merge(YamlConfiguration current, YamlConfiguration defaults, Properties fingerprints) {
        ConfigurationSection existingTasks = current.getConfigurationSection("tasks");
        ConfigurationSection defaultTasks = defaults.getConfigurationSection("tasks");
        if (existingTasks == null || defaultTasks == null || defaultTasks.getKeys(false).isEmpty()) {
            throw new IllegalArgumentException("Brak poprawnej sekcji tasks; nie nadpisano konfiguracji");
        }
        int added = 0;
        int updated = 0;
        for (String id : defaultTasks.getKeys(false)) {
            ConfigurationSection source = defaultTasks.getConfigurationSection(id);
            if (source == null) throw new IllegalArgumentException("Błędna domyślna definicja: " + id);
            if (!existingTasks.contains(id)) {
                copy(source, existingTasks.createSection(id));
                added++;
                continue;
            }
            ConfigurationSection destination = existingTasks.getConfigurationSection(id);
            if (destination == null) continue; // An explicit custom scalar is not a missing task.
            String expected = fingerprints.getProperty(id);
            if (expected != null && expected.equals(fingerprint(destination))) {
                existingTasks.set(id, null);
                copy(source, existingTasks.createSection(id));
                updated++;
            }
        }
        // These exact invalid legacy material names have unambiguous successors in the target API.
        // Do not change other custom rewards, amounts, objectives or fields.
        for (String id : existingTasks.getKeys(false)) {
            ConfigurationSection task = existingTasks.getConfigurationSection(id);
            if (task == null) continue;
            renameLegacyMaterial(task, "reward-item");
            renameLegacyMaterial(task, "target");
            ConfigurationSection combo = task.getConfigurationSection("combo");
            if (combo != null) {
                for (String part : combo.getKeys(false)) {
                    ConfigurationSection step = combo.getConfigurationSection(part);
                    if (step != null) renameLegacyMaterial(step, "target");
                }
            }
        }
        return new Result(added, updated);
    }

    private static void renameLegacyMaterial(ConfigurationSection task, String field) {
        String old = task.getString(field, "");
        if ("SCUTE".equals(old)) task.set(field, "TURTLE_SCUTE");
        else if ("CHAIN".equals(old)) task.set(field, "IRON_CHAIN");
    }

    private static void copy(ConfigurationSection source, ConfigurationSection destination) {
        for (String key : source.getKeys(false)) {
            ConfigurationSection nested = source.getConfigurationSection(key);
            if (nested != null) copy(nested, destination.createSection(key));
            else destination.set(key, source.get(key));
        }
    }

    static String fingerprint(ConfigurationSection task) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (Map.Entry<String, Object> entry : new TreeMap<>(task.getValues(true)).entrySet()) {
                Object value = entry.getValue();
                if (value instanceof ConfigurationSection) continue;
                String type;
                if (value instanceof Boolean) type = "boolean";
                else if (value instanceof Number) type = "number";
                else if (value instanceof String) type = "string";
                else return ""; // Unknown custom structures cannot match a shipped scalar-only definition.
                add(digest, entry.getKey());
                add(digest, type);
                add(digest, value.toString());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime", ex);
        }
    }

    private static void add(MessageDigest digest, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        digest.update(bytes);
    }

    record Result(int added, int updated) { }
}
