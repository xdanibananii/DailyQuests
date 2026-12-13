package pl.dailyquests;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/** A linear increase keeps repeated fights longer without exponential health growth. */
record DragonBossSettings(boolean enabled, double baseHealth, double increasePerLevel, double maxHealth) {
    static final DragonBossSettings DEFAULT = new DragonBossSettings(true, 200, 0.25, 1000);

    DragonBossSettings {
        if (!Double.isFinite(baseHealth) || baseHealth < 1
                || !Double.isFinite(increasePerLevel) || increasePerLevel < 0
                || !Double.isFinite(maxHealth) || maxHealth < baseHealth) {
            throw new IllegalArgumentException("Życie smoka musi być dodatnie, przyrost nieujemny, a limit co najmniej równy bazowemu życiu");
        }
    }

    double healthForLevel(int level) {
        if (level < 1) throw new IllegalArgumentException("Poziom smoka zaczyna się od 1");
        return Math.min(maxHealth, baseHealth * (1.0 + (level - 1L) * increasePerLevel));
    }

    static DragonBossSettings load(FileConfiguration config) {
        if (config.contains("end-dragon", true) && !config.isConfigurationSection("end-dragon")) {
            throw new IllegalArgumentException("end-dragon musi być sekcją konfiguracji");
        }
        Object enabled = config.get("end-dragon.enabled", true);
        if (!(enabled instanceof Boolean flag)) throw new IllegalArgumentException("end-dragon.enabled musi być true albo false");
        return new DragonBossSettings(flag, number(config, "base-health", 200),
                number(config, "health-increase-per-level", 0.25), number(config, "max-health", 1000));
    }

    private static double number(FileConfiguration config, String key, double fallback) {
        Object value = config.get("end-dragon." + key, fallback);
        if (!(value instanceof Number number)) throw new IllegalArgumentException("end-dragon." + key + " musi być liczbą");
        return number.doubleValue();
    }

    static void installDefaults(JavaPlugin plugin) {
        FileConfiguration config = plugin.getConfig();
        if (config.contains("end-dragon", true) && !config.isConfigurationSection("end-dragon")) return;
        String[] keys = {"enabled", "base-health", "health-increase-per-level", "max-health"};
        Object[] values = {true, 200.0, 0.25, 1000.0};
        boolean changed = false;
        for (int i = 0; i < keys.length; i++) {
            String path = "end-dragon." + keys[i];
            if (!config.isSet(path)) { config.set(path, values[i]); changed = true; }
        }
        if (changed) plugin.saveConfig();
    }
}
