package pl.dailyquests;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Repairs exact former default display text without replacing any task definition. */
final class TaskTextMigration {
    private static final String MARKER = "quest-pool-v19.done";
    private static final String ORIGINALS = "task-text-v19-originals.yml";
    private static final Pattern TEXT_PATH = Pattern.compile(
            "[a-z0-9_]+\\.(?:name|description|combo\\.[a-z0-9_]+\\.label)");

    private TaskTextMigration() { }

    static boolean migrate(JavaPlugin plugin) {
        Path directory = plugin.getDataFolder().toPath();
        try {
            if (completed(directory.resolve(MARKER))) return true;
            try (InputStream defaultsStream = plugin.getResource("tasks.yml");
                 InputStream originalsStream = plugin.getResource(ORIGINALS)) {
                if (defaultsStream == null || originalsStream == null) {
                    throw new IOException("Brak zasobów migracji opisów v19 w pliku JAR");
                }
                YamlConfiguration defaults = new YamlConfiguration();
                defaults.load(new InputStreamReader(defaultsStream, StandardCharsets.UTF_8));
                YamlConfiguration originals = new YamlConfiguration();
                originals.load(new InputStreamReader(originalsStream, StandardCharsets.UTF_8));
                int changed = migrate(directory, defaults, originals);
                plugin.getLogger().info("Opisy v19: poprawiono " + changed
                        + " dawnych tekstów domyślnych; własne teksty i ustawienia zadań zachowano.");
                return true;
            }
        } catch (Exception ex) {
            plugin.getLogger().warning("Migracja opisów v19 nie została zakończona: " + ex.getMessage()
                    + ". Zostanie ponowiona przy kolejnym starcie; kopia przed zmianą to tasks.pre-v19.yml.");
            return false;
        }
    }

    // Independent of Bukkit's server lifecycle so a real existing installation can be tested.
    static int migrate(Path directory, YamlConfiguration defaults, YamlConfiguration originals) throws Exception {
        Path marker = directory.resolve(MARKER);
        if (completed(marker)) return 0;
        YamlConfiguration current = new YamlConfiguration();
        // Strict loading is intentional: malformed/missing files must never be replaced with defaults.
        current.load(directory.resolve("tasks.yml").toFile());
        int changed = merge(current, defaults, originals);
        if (changed > 0) TaskPoolMigration.saveWithBackup(directory, current, "v19");
        // If this write fails after the atomic YAML replacement, the exact-text comparison makes retry safe.
        Files.createFile(marker);
        return changed;
    }

    private static boolean completed(Path marker) throws IOException {
        if (!Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) return false;
        if (!Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Znacznik v19 nie jest zwykłym plikiem: " + marker.getFileName());
        }
        return true;
    }

    static int merge(YamlConfiguration current, YamlConfiguration defaults, YamlConfiguration originals) {
        ConfigurationSection existingTasks = current.getConfigurationSection("tasks");
        ConfigurationSection defaultTasks = defaults.getConfigurationSection("tasks");
        ConfigurationSection originalTexts = originals.getConfigurationSection("tasks");
        if (existingTasks == null || defaultTasks == null || originalTexts == null
                || defaultTasks.getKeys(false).isEmpty() || originalTexts.getKeys(false).isEmpty()
                || !originals.getKeys(false).equals(Set.of("tasks"))) {
            throw new IllegalArgumentException("Brak poprawnych sekcji migracji opisów v19");
        }

        List<TextChange> changes = new ArrayList<>();
        int recognizedFields = 0;
        for (Map.Entry<String, Object> entry : originalTexts.getValues(true).entrySet()) {
            if (entry.getValue() instanceof ConfigurationSection) continue;
            String path = entry.getKey();
            if (!TEXT_PATH.matcher(path).matches() || !(entry.getValue() instanceof List<?> candidates)
                    || candidates.isEmpty() || candidates.stream().anyMatch(value -> !(value instanceof String))) {
                throw new IllegalArgumentException("Niedozwolone pole lub treść migracji v19: " + path);
            }
            Object replacement = defaultTasks.get(path);
            if (!(replacement instanceof String text)) {
                throw new IllegalArgumentException("Brak poprawionego tekstu v19: " + path);
            }
            recognizedFields++;
            // A missing field, a scalar task/COMBO, or any administrator-written text remains untouched.
            Object currentText = existingTasks.get(path);
            if (currentText instanceof String oldText && candidates.contains(oldText) && !oldText.equals(text)) {
                changes.add(new TextChange(path, text));
            }
        }
        if (recognizedFields == 0) throw new IllegalArgumentException("Pusta lista dawnych tekstów v19");
        // Validate the entire resource before changing even one field in the caller's configuration.
        for (TextChange change : changes) existingTasks.set(change.path(), change.text());
        return changes.size();
    }

    private record TextChange(String path, String text) { }
}
