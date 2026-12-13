package pl.dailyquests;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DragonBossSettingsTest {
    @Test void defaultProgressionAddsAQuarterOfBaseHealthAndStopsAtTheCap() {
        DragonBossSettings settings = DragonBossSettings.DEFAULT;
        assertTrue(settings.enabled());
        assertEquals(200, settings.healthForLevel(1));
        assertEquals(250, settings.healthForLevel(2));
        assertEquals(400, settings.healthForLevel(5));
        assertEquals(650, settings.healthForLevel(10));
        assertEquals(1000, settings.healthForLevel(17));
        assertEquals(1000, settings.healthForLevel(18));
        assertEquals(1000, settings.healthForLevel(Integer.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> settings.healthForLevel(0));
        assertThrows(IllegalArgumentException.class, () -> settings.healthForLevel(-1));
    }

    @Test void growthIsLinearFromTheConfiguredBaseRatherThanCompounded() {
        DragonBossSettings settings = new DragonBossSettings(true, 400, 0.1, 2000);
        assertEquals(400, settings.healthForLevel(1));
        assertEquals(440, settings.healthForLevel(2), 0.000001);
        assertEquals(560, settings.healthForLevel(5), 0.000001);
        assertEquals(760, settings.healthForLevel(10), 0.000001);
        assertEquals(2000, settings.healthForLevel(Integer.MAX_VALUE));
        assertEquals(200, new DragonBossSettings(false, 200, 0, 1000).healthForLevel(Integer.MAX_VALUE));
        assertEquals(1, new DragonBossSettings(true, 1, 1, 1).healthForLevel(1));
    }

    @Test void validHugeInputsStillProduceFiniteCappedHealth() {
        DragonBossSettings settings = new DragonBossSettings(true, Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE);
        assertEquals(Double.MAX_VALUE, settings.healthForLevel(1));
        assertEquals(Double.MAX_VALUE, settings.healthForLevel(Integer.MAX_VALUE));
        assertTrue(Double.isFinite(settings.healthForLevel(Integer.MAX_VALUE)));
    }

    @Test void constructorRejectsNonFiniteHealthGrowthAndCapsAsWellAsInvalidBounds() {
        for (double invalid : new double[]{Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> new DragonBossSettings(true, invalid, 0.25, 1000));
            assertThrows(IllegalArgumentException.class, () -> new DragonBossSettings(true, 200, invalid, 1000));
            assertThrows(IllegalArgumentException.class, () -> new DragonBossSettings(true, 200, 0.25, invalid));
        }
        for (double invalidBase : new double[]{0, -1, 0.999}) {
            assertThrows(IllegalArgumentException.class, () -> new DragonBossSettings(true, invalidBase, 0.25, 1000));
        }
        assertThrows(IllegalArgumentException.class, () -> new DragonBossSettings(true, 200, -0.01, 1000));
        assertThrows(IllegalArgumentException.class, () -> new DragonBossSettings(true, 200, 0.25, 199));
    }

    @Test void loadUsesDefaultsForMissingFieldsAndHonorsCustomSettings() {
        YamlConfiguration config = new YamlConfiguration();
        assertEquals(DragonBossSettings.DEFAULT, DragonBossSettings.load(config));
        config.set("end-dragon.enabled", false);
        config.set("end-dragon.base-health", 300.0);
        config.set("end-dragon.health-increase-per-level", 0.5);
        config.set("end-dragon.max-health", 750.0);
        DragonBossSettings settings = DragonBossSettings.load(config);
        assertEquals(new DragonBossSettings(false, 300, 0.5, 750), settings);
        assertEquals(450, settings.healthForLevel(2));
        assertEquals(750, settings.healthForLevel(5));
    }

    @Test void invalidConfiguredValuesAndScalarNamespaceAreRejected() {
        for (String field : new String[]{"base-health", "health-increase-per-level", "max-health"}) {
            for (double invalid : new double[]{Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
                YamlConfiguration config = new YamlConfiguration();
                config.set("end-dragon." + field, invalid);
                assertThrows(IllegalArgumentException.class, () -> DragonBossSettings.load(config), field);
            }
        }
        YamlConfiguration config = new YamlConfiguration();
        config.set("end-dragon.base-health", 0);
        assertThrows(IllegalArgumentException.class, () -> DragonBossSettings.load(config));
        config.set("end-dragon.base-health", 200);
        config.set("end-dragon.health-increase-per-level", -1);
        assertThrows(IllegalArgumentException.class, () -> DragonBossSettings.load(config));
        config.set("end-dragon.health-increase-per-level", 0.25);
        config.set("end-dragon.max-health", 199);
        assertThrows(IllegalArgumentException.class, () -> DragonBossSettings.load(config));
        config.set("end-dragon", "administrator-owned-scalar");
        assertThrows(IllegalArgumentException.class, () -> DragonBossSettings.load(config));
    }

    @Test void installingMissingDefaultsPreservesCustomValuesAndOnlySavesOnce() {
        YamlConfiguration config = new YamlConfiguration();
        config.set("end-dragon.enabled", false);
        config.set("end-dragon.base-health", 350.0);
        config.set("end-dragon.owner-note", "My progression");
        config.set("other-plugin-option", 123);
        JavaPlugin plugin = mock(JavaPlugin.class);
        when(plugin.getConfig()).thenReturn(config);

        DragonBossSettings.installDefaults(plugin);

        assertFalse(config.getBoolean("end-dragon.enabled"));
        assertEquals(350, config.getDouble("end-dragon.base-health"));
        assertEquals(0.25, config.getDouble("end-dragon.health-increase-per-level"));
        assertEquals(1000, config.getDouble("end-dragon.max-health"));
        assertEquals("My progression", config.getString("end-dragon.owner-note"));
        assertEquals(123, config.getInt("other-plugin-option"));
        String installed = config.saveToString();
        DragonBossSettings.installDefaults(plugin);
        assertEquals(installed, config.saveToString());
        verify(plugin, times(1)).saveConfig();
    }

    @Test void installingDefaultsDoesNotReplaceAnAdministratorScalarNamespace() {
        YamlConfiguration config = new YamlConfiguration();
        config.set("end-dragon", "configured elsewhere");
        config.set("owner-note", "keep");
        JavaPlugin plugin = mock(JavaPlugin.class);
        when(plugin.getConfig()).thenReturn(config);
        String before = config.saveToString();

        DragonBossSettings.installDefaults(plugin);

        assertEquals(before, config.saveToString());
        verify(plugin, never()).saveConfig();
    }
}
