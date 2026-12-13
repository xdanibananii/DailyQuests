package pl.dailyquests;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.logging.Logger;

/** Fail closed on malformed NPC state and do not truncate the previous file during a save. */
final class NpcStateFiles {
    static YamlConfiguration load(File file, Logger logger) {
        YamlConfiguration yaml = new YamlConfiguration();
        if (!file.exists()) return yaml;
        try { yaml.load(file); return yaml; }
        catch (IOException | org.bukkit.configuration.InvalidConfigurationException ex) {
            logger.warning("Nie można odczytać " + file.getName() + "; plik pozostaje bez zmian: " + ex.getMessage());
            return null;
        }
    }

    static boolean save(YamlConfiguration yaml, File file, Logger logger) {
        Path temporary = null;
        try {
            temporary = Files.createTempFile(file.toPath().getParent(), "npc-", ".tmp");
            yaml.save(temporary.toFile());
            try { Files.move(temporary, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException ex) { Files.move(temporary, file.toPath(), StandardCopyOption.REPLACE_EXISTING); }
            return true;
        } catch (IOException ex) {
            logger.warning("Nie zapisano " + file.getName() + ": " + ex.getMessage());
            return false;
        } finally {
            if (temporary != null) try { Files.deleteIfExists(temporary); } catch (IOException ignored) { }
        }
    }

    private NpcStateFiles() { }
}
