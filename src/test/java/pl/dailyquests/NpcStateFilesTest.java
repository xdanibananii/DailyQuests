package pl.dailyquests;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class NpcStateFilesTest {
    private static final Logger LOG = Logger.getLogger("npc-state-test");
    @TempDir Path directory;

    @Test void malformedNpcYamlIsRejectedWithoutReplacingTheOriginal() throws Exception {
        Path file = directory.resolve("cartographer_npc.yml");
        String invalid = "name: '&6Mój Krzusław'\nworld: [broken\n";
        Files.writeString(file, invalid);
        assertNull(NpcStateFiles.load(file.toFile(), LOG));
        assertEquals(invalid, Files.readString(file));
    }

    @Test void movingNpcPreservesCustomNameAndUnrelatedConfiguration() throws Exception {
        Path file = directory.resolve("snaf_npc.yml");
        Files.writeString(file, "name: '&aKucharz Jaś'\nworld: world\nx: 1.5\ncustom.flag: true\n");
        YamlConfiguration yaml = NpcStateFiles.load(file.toFile(), LOG);
        yaml.set("x", 200.5);
        assertTrue(NpcStateFiles.save(yaml, file.toFile(), LOG));
        YamlConfiguration reloaded = NpcStateFiles.load(file.toFile(), LOG);
        assertEquals("&aKucharz Jaś", reloaded.getString("name"));
        assertEquals(200.5, reloaded.getDouble("x"));
        assertTrue(reloaded.getBoolean("custom.flag"));
        try (var files = Files.list(directory)) { assertEquals(1, files.count()); }
    }

    @Test void missingNpcFileStartsEmptyWithoutWritingAnything() throws Exception {
        Path file = directory.resolve("new_npc.yml");
        assertTrue(NpcStateFiles.load(file.toFile(), LOG).getKeys(false).isEmpty());
        assertFalse(Files.exists(file));
    }

    @Test void failedReplacementDoesNotLeaveTemporaryFileOrDestroyOriginalDirectory() throws Exception {
        Path target = directory.resolve("snaf_npc.yml");
        Files.createDirectory(target);
        Files.writeString(target.resolve("keep.txt"), "preserve me");
        assertFalse(NpcStateFiles.save(new YamlConfiguration(), target.toFile(), LOG));
        assertEquals("preserve me", Files.readString(target.resolve("keep.txt")));
        try (var files = Files.list(directory)) { assertEquals(1, files.count()); }
    }
}
