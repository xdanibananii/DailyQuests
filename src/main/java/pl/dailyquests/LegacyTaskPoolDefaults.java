package pl.dailyquests;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/** Recognizes complete historical defaults before any legacy migration changes the user's pool. */
final class LegacyTaskPoolDefaults {
    static final String RESOURCE = "legacy-task-pool-fingerprints.properties";

    private LegacyTaskPoolDefaults() { }

    static Set<String> recognizedIds(JavaPlugin plugin, ConfigurationSection originalTasks) {
        try (InputStream input = plugin.getResource(RESOURCE)) {
            if (input == null || originalTasks == null) throw new IOException("Brak danych rozpoznawania pierwotnych zadań");
            Properties properties = new Properties();
            properties.load(new InputStreamReader(input, StandardCharsets.UTF_8));
            if (properties.isEmpty()) throw new IOException("Pusty zasób historycznych definicji");
            Map<String, Set<String>> known = new HashMap<>();
            for (String id : properties.stringPropertyNames()) {
                String value = properties.getProperty(id);
                if (id.isBlank() || !value.matches("[0-9a-f]{64}(,[0-9a-f]{64})*"))
                    throw new IOException("Nieprawidłowy fingerprint zadania " + id);
                known.put(id, Set.of(value.split(",")));
            }
            Set<String> recognized = new HashSet<>();
            for (String id : originalTasks.getKeys(false)) {
                ConfigurationSection definition = originalTasks.getConfigurationSection(id);
                Set<String> fingerprints = known.get(id);
                if (definition == null || fingerprints == null || hasEmptyCustomSection(definition)) continue;
                if (fingerprints.contains(TaskPoolMigration.fingerprint(definition))) recognized.add(id);
            }
            return Set.copyOf(recognized);
        } catch (Exception ex) {
            plugin.getLogger().warning("Nie rozpoznano historycznych zadań; istniejące definicje pozostają chronione: "
                    + ex.getMessage());
            return Set.of();
        }
    }

    private static boolean hasEmptyCustomSection(ConfigurationSection definition) {
        for (Object value : definition.getValues(true).values()) {
            if (value instanceof ConfigurationSection section && section.getKeys(false).isEmpty()) return true;
        }
        return false;
    }
}
