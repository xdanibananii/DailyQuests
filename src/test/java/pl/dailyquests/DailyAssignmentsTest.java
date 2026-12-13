package pl.dailyquests;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DailyAssignmentsTest {
    private Connection db;
    private DailyQuestsPlugin plugin;
    private Player player;
    private YamlConfiguration pool;
    private YamlConfiguration config;
    private final UUID uuid = UUID.randomUUID();
    private static final String DAY = "2026-12-13";

    @BeforeEach void setup() throws Exception {
        db = DriverManager.getConnection("jdbc:sqlite::memory:");
        sql("CREATE TABLE player_tasks(uuid TEXT,day TEXT,slot INTEGER,task_id TEXT,progress INTEGER DEFAULT 0,claimed INTEGER DEFAULT 0,PRIMARY KEY(uuid,day,slot))");
        sql("CREATE TABLE task_history(uuid TEXT,task_id TEXT,assigned_day TEXT,PRIMARY KEY(uuid,task_id,assigned_day))");
        sql("CREATE TABLE combo_progress(uuid TEXT,day TEXT,task_id TEXT,part INTEGER,progress INTEGER)");
        plugin = mock(DailyQuestsPlugin.class, CALLS_REAL_METHODS);
        config = new YamlConfiguration(); pool = new YamlConfiguration(); pool.createSection("tasks");
        doReturn(config).when(plugin).getConfig();
        doReturn(Logger.getAnonymousLogger()).when(plugin).getLogger();
        set("db", db); set("tasksConfig", pool);
        set("cache", new ConcurrentHashMap<>()); set("cacheDay", new ConcurrentHashMap<>());
        set("questCalendar", new QuestCalendar(Clock.fixed(Instant.parse(DAY + "T12:00:00Z"), ZoneOffset.UTC), ignored -> {}));
        player = mock(Player.class); when(player.getUniqueId()).thenReturn(uuid);
        for (int i = 0; i < 10; i++) define("base" + i, "OVERWORLD", false);
    }
    @AfterEach void close() throws Exception { db.close(); }

    @Test void temporarilyHiddenOverworldAssignmentKeepsItsSlotAndProgress() throws Exception {
        for (int i = 0; i < 5; i++) assign(i, "base" + i, i);
        pool.set("tasks.base4.requires-nether", true);
        assertEquals(4, tasks().size());
        assertEquals(5, scalar("SELECT COUNT(*) FROM player_tasks"));
        config.set("dimensions.nether-enabled", true); clearCache();
        assertEquals(5, tasks().size());
        assertEquals(5, scalar("SELECT COUNT(*) FROM player_tasks"));
        assertEquals(4, scalar("SELECT progress FROM player_tasks WHERE task_id='base4'"));
    }

    @Test void missingDefinitionPausesReplacementAndCanBeRestoredWithoutNewRewardSlots() throws Exception {
        for (int i = 0; i < 5; i++) assign(i, "base" + i, i);
        pool.set("tasks.base3", null);
        assertEquals(4, tasks().size());
        assertEquals(5, scalar("SELECT COUNT(*) FROM player_tasks"));
        define("base3", "OVERWORLD", false); clearCache();
        assertEquals(5, tasks().size());
        assertEquals(3, scalar("SELECT progress FROM player_tasks WHERE task_id='base3'"));
    }

    @Test void disabledExtraDimensionsArePreservedWithoutReplacingBaseQuests() throws Exception {
        for (int i = 0; i < 5; i++) assign(i, "base" + i, i);
        for (int i = 0; i < 3; i++) {
            define("nether" + i, "NETHER", false); assign(5 + i, "nether" + i, i);
            define("end" + i, "THE_END", false); assign(8 + i, "end" + i, i);
        }
        assertEquals(5, tasks().size());
        config.set("dimensions.end-enabled", true); clearCache();
        assertEquals(8, tasks().size());
        config.set("dimensions.nether-enabled", true); clearCache();
        assertEquals(11, tasks().size());
        assertEquals(11, scalar("SELECT COUNT(*) FROM player_tasks"));
    }

    @Test void historyExhaustionDoesNotReassignRecentObjectives() throws Exception {
        for (int i = 0; i < 10; i++) sql("INSERT INTO task_history VALUES('" + uuid + "','base" + i + "','2026-12-12')");
        assertTrue(tasks().isEmpty());
        assertEquals(0, scalar("SELECT COUNT(*) FROM player_tasks"));
        assertTrue(tasks().isEmpty());
    }

    @Test void dailyquestAliasShowsHelpInsteadOfOpeningPanel() {
        Command command = mock(Command.class); when(command.getName()).thenReturn("zadania");
        CommandSender sender = mock(CommandSender.class);
        assertTrue(plugin.onCommand(sender, command, "dailyquest", new String[0]));
        verify(sender, atLeastOnce()).sendMessage(contains("/dailyquest"));
        assertTrue(plugin.onTabComplete(sender, command, "dailyquest", new String[0]).isEmpty());
    }

    @Test void rerollChargesOnlyTheShownUnclaimedAssignment() throws Exception {
        assign(0, "base0", 7);
        var charges = new java.util.concurrent.atomic.AtomicInteger();
        assertTrue(DailyQuestsPlugin.rerollDailyTask(db, uuid, DAY, "base0", "base1", charges::incrementAndGet, () -> fail("No rollback")));
        assertFalse(DailyQuestsPlugin.rerollDailyTask(db, uuid, DAY, "base0", "base2", charges::incrementAndGet, () -> fail("No delivery")));
        assertEquals(1, charges.get());
        assertEquals(0, scalar("SELECT progress FROM player_tasks WHERE task_id='base1'"));
    }

    @Test void rerollPaymentFailurePreservesAssignmentProgressAndXp() throws Exception {
        assign(0, "base0", 7);
        var levels = new java.util.concurrent.atomic.AtomicInteger(10);
        assertThrows(IllegalStateException.class, () -> DailyQuestsPlugin.rerollDailyTask(db, uuid, DAY, "base0", "base1", () -> {
            levels.set(5); throw new IllegalStateException("XP update failed");
        }, () -> levels.set(10)));
        assertEquals(10, levels.get());
        assertEquals(7, scalar("SELECT progress FROM player_tasks WHERE task_id='base0'"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM player_tasks WHERE task_id='base1'"));
    }

    @Test void malformedConfigDoesNotReplaceCurrentSettingsOnReload(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) throws Exception {
        java.nio.file.Files.writeString(directory.resolve("config.yml"), "dimensions: [broken");
        doReturn(directory.toFile()).when(plugin).getDataFolder();
        config.set("dimensions.nether-enabled", true);
        Command command = mock(Command.class); when(command.getName()).thenReturn("zadania");
        CommandSender sender = mock(CommandSender.class); when(sender.hasPermission("dailyquests.admin")).thenReturn(true);
        assertTrue(plugin.onCommand(sender, command, "dq", new String[]{"reload"}));
        verify(plugin, never()).reloadConfig();
        assertTrue(config.getBoolean("dimensions.nether-enabled"));
        assertEquals("dimensions: [broken", java.nio.file.Files.readString(directory.resolve("config.yml")));
    }

    private void define(String id, String dimension, boolean nether) {
        String path = "tasks." + id + ".";
        pool.set(path + "type", "KILL"); pool.set(path + "target", id.toUpperCase());
        pool.set(path + "amount", 20); pool.set(path + "dimension", dimension);
        pool.set(path + "requires-nether", nether);
    }
    private void assign(int slot, String id, int progress) throws Exception {
        sql("INSERT INTO player_tasks VALUES('" + uuid + "','" + DAY + "'," + slot + ",'" + id + "'," + progress + ",0)");
        sql("INSERT INTO task_history VALUES('" + uuid + "','" + id + "','" + DAY + "')");
    }
    private List<?> tasks() throws Exception {
        Method method = DailyQuestsPlugin.class.getDeclaredMethod("ensureTasks", Player.class); method.setAccessible(true);
        return (List<?>) method.invoke(plugin, player);
    }
    private void set(String name, Object value) throws Exception { Field field = DailyQuestsPlugin.class.getDeclaredField(name); field.setAccessible(true); field.set(plugin, value); }
    private void clearCache() throws Exception {
        Field field = DailyQuestsPlugin.class.getDeclaredField("cache"); field.setAccessible(true); ((Map<?, ?>) field.get(plugin)).clear();
    }
    private void sql(String value) throws Exception { try (var s = db.createStatement()) { s.execute(value); } }
    private int scalar(String value) throws Exception { try (var s = db.createStatement(); var r = s.executeQuery(value)) { assertTrue(r.next()); return r.getInt(1); } }
}
