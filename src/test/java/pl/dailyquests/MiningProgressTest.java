package pl.dailyquests;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.MockedStatic;

import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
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

/** Real quest handlers, shipped task definitions and SQLite; Bukkit/world objects are controlled doubles. */
class MiningProgressTest {
    private static final String DAY = "2026-12-13";
    private static final String DIAMONDS = "break_diamond_block";
    private static final String PLANKS = "diversity_place_oak_planks";
    private final UUID uuid = UUID.randomUUID();
    private final UUID worldId = UUID.randomUUID();
    private Connection db;
    private DailyQuestsPlugin plugin;
    private Player player;
    private World world;
    private MockedStatic<Bukkit> bukkit;

    @BeforeEach void setup() throws Exception {
        db = DriverManager.getConnection("jdbc:sqlite::memory:");
        sql("CREATE TABLE player_tasks(uuid TEXT,day TEXT,slot INTEGER,task_id TEXT,progress INTEGER DEFAULT 0,claimed INTEGER DEFAULT 0,PRIMARY KEY(uuid,day,slot))");
        sql("CREATE TABLE task_history(uuid TEXT,task_id TEXT,assigned_day TEXT,PRIMARY KEY(uuid,task_id,assigned_day))");
        sql("CREATE TABLE combo_progress(uuid TEXT,day TEXT,task_id TEXT,part INTEGER,progress INTEGER,PRIMARY KEY(uuid,day,task_id,part))");
        sql("CREATE TABLE quest_unique_events(uuid TEXT,day TEXT,task_id TEXT,event_type TEXT,event_key TEXT,PRIMARY KEY(uuid,day,task_id,event_type,event_key))");
        sql("CREATE TABLE weekly_tasks(uuid TEXT,week TEXT,progress INTEGER,claimed INTEGER,challenge_id TEXT,PRIMARY KEY(uuid,week))");
        sql("CREATE TABLE placed_wood_blocks(world TEXT,x INTEGER,y INTEGER,z INTEGER,material TEXT,PRIMARY KEY(world,x,y,z))");
        WeeklyProgressStore.initialize(db);

        YamlConfiguration defaults = new YamlConfiguration();
        try (var source = getClass().getResourceAsStream("/tasks.yml")) {
            assertNotNull(source);
            defaults.load(new InputStreamReader(source, StandardCharsets.UTF_8));
        }
        YamlConfiguration pool = new YamlConfiguration();
        for (String id : List.of(DIAMONDS, PLANKS)) {
            defaults.getConfigurationSection("tasks." + id).getValues(true).forEach((key, value) -> {
                if (!(value instanceof ConfigurationSection)) pool.set("tasks." + id + "." + key, value);
            });
        }
        define(pool, "ore", "BREAK", "DIAMOND_ORE", 2);
        define(pool, "crop", "BREAK", "WHEAT", 2);
        define(pool, "combo", "COMBO", "ANY", 2);
        definePart(pool, "diamonds", "BREAK", "DIAMOND_BLOCK", 2);
        definePart(pool, "planks", "PLACE", "OAK_PLANKS", 3);

        plugin = mock(DailyQuestsPlugin.class, CALLS_REAL_METHODS);
        doReturn(new YamlConfiguration()).when(plugin).getConfig();
        doReturn(Logger.getAnonymousLogger()).when(plugin).getLogger();
        set("db", db); set("tasksConfig", pool);
        set("cache", new ConcurrentHashMap<>()); set("cacheDay", new ConcurrentHashMap<>());
        set("questCalendar", new QuestCalendar(Clock.fixed(Instant.parse(DAY + "T12:00:00Z"), ZoneOffset.UTC), ignored -> {}));
        set("questProgressStore", new QuestProgressStore(db, plugin.getLogger()));
        set("weeklyProgressStore", new WeeklyProgressStore(db, plugin.getLogger()));
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(uuid);
        when(player.getName()).thenReturn("Miner");
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        world = mock(World.class);
        when(world.getUID()).thenReturn(worldId);
        when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
        when(player.getWorld()).thenReturn(world);
        bukkit = mockStatic(Bukkit.class);
        int slot = 0;
        for (String id : List.of(DIAMONDS, PLANKS, "ore", "crop", "combo")) {
            sql("INSERT INTO player_tasks VALUES('" + uuid + "','" + DAY + "'," + slot++ + ",'" + id + "',0,0)");
            sql("INSERT INTO task_history VALUES('" + uuid + "','" + id + "','" + DAY + "')");
        }
    }

    @AfterEach void close() throws Exception {
        if (bukkit != null) bukkit.close();
        if (db != null) db.close();
    }

    @Test void twoPlacedDiamondBlocksCompleteTheShippedQuestAndSurviveReload() throws Exception {
        for (int x = 1; x <= 2; x++) {
            Block diamond = block(Material.DIAMOND_BLOCK, x);
            place(diamond);
            legacyPlacedMarker(x, Material.DIAMOND_BLOCK);
            plugin.onBreak(new BlockBreakEvent(diamond, player));
            assertEquals(x, progress(DIAMONDS));
            assertEquals(x, cachedProgress(DIAMONDS));
        }
        assertEquals(2, scalar("SELECT COUNT(*) FROM placed_wood_blocks"), "Old markers are ignored without deleting old data");
        assertEquals(0, scalar("SELECT claimed FROM player_tasks WHERE task_id='" + DIAMONDS + "'"));
        reloadProgress();
        assertEquals(2, cachedProgress(DIAMONDS));
        plugin.onBreak(new BlockBreakEvent(block(Material.DIAMOND_BLOCK, 3), player));
        assertEquals(2, progress(DIAMONDS));
        bukkit.verify(() -> Bukkit.broadcast(any(Component.class)), times(1));
    }

    @Test void placedBlocksAdvanceBothPartsOfAComboAndTheirPersistentProgress() throws Exception {
        for (int x = 1; x <= 2; x++) {
            legacyPlacedMarker(x, Material.DIAMOND_BLOCK);
            plugin.onBreak(new BlockBreakEvent(block(Material.DIAMOND_BLOCK, x), player));
        }
        assertEquals(1, progress("combo"));
        assertEquals(2, scalar("SELECT progress FROM combo_progress WHERE task_id='combo' AND part=0"));
        for (int x = 10; x < 13; x++) place(block(Material.OAK_PLANKS, x));
        assertEquals(2, progress("combo"));
        assertEquals(3, progress(PLANKS));
        assertEquals(3, scalar("SELECT progress FROM combo_progress WHERE task_id='combo' AND part=1"));
        reloadProgress();
        assertEquals(2, cachedProgress("combo"));
        place(block(Material.OAK_PLANKS, 10));
        assertEquals(3, progress(PLANKS), "The separate unique-location rule for PLACE remains intact");
        bukkit.verify(() -> Bukkit.broadcast(any(Component.class)), times(2));
    }

    @Test void freshAssignmentCountsItsFirstBreakImmediately() throws Exception {
        sql("DELETE FROM player_tasks");
        sql("DELETE FROM task_history");
        plugin.onBreak(new BlockBreakEvent(block(Material.DIAMOND_BLOCK, 1), player));
        assertEquals(5, scalar("SELECT COUNT(*) FROM player_tasks"));
        assertEquals(1, progress(DIAMONDS));
        assertEquals(1, cachedProgress(DIAMONDS));
        assertTrue(db.getAutoCommit());
    }

    @Test void cancellationDoesNotAdvanceTheQuest() throws Exception {
        BlockBreakEvent event = new BlockBreakEvent(block(Material.DIAMOND_BLOCK, 1), player);
        event.setCancelled(true);
        plugin.onBreak(event);
        assertEquals(0, progress(DIAMONDS));
        bukkit.verifyNoInteractions();
    }

    @ParameterizedTest
    @EnumSource(value = GameMode.class, names = "SURVIVAL", mode = EnumSource.Mode.EXCLUDE)
    void nonSurvivalBreakingDoesNotAdvanceTheQuest(GameMode mode) throws Exception {
        when(player.getGameMode()).thenReturn(mode);
        plugin.onBreak(new BlockBreakEvent(block(Material.DIAMOND_BLOCK, 1), player));
        assertEquals(0, progress(DIAMONDS));
        bukkit.verifyNoInteractions();
    }

    @Test void overworldQuestStillRequiresItsOwnDimension() throws Exception {
        when(world.getEnvironment()).thenReturn(World.Environment.NETHER);
        plugin.onBreak(new BlockBreakEvent(block(Material.DIAMOND_BLOCK, 1), player));
        assertEquals(0, progress(DIAMONDS));
        assertEquals(0, progress("combo"));
    }

    @Test void regularAndDeepslatePlacedOreBothCountForTheOreTarget() throws Exception {
        legacyPlacedMarker(1, Material.DIAMOND_ORE);
        legacyPlacedMarker(2, Material.DEEPSLATE_DIAMOND_ORE);
        plugin.onBreak(new BlockBreakEvent(block(Material.DIAMOND_ORE, 1), player));
        plugin.onBreak(new BlockBreakEvent(block(Material.DEEPSLATE_DIAMOND_ORE, 2), player));
        assertEquals(2, progress("ore"));
        assertEquals(0, progress(DIAMONDS));
    }

    @Test void cropsStillNeedToBeMature() throws Exception {
        Block wheat = block(Material.WHEAT, 1);
        Ageable age = mock(Ageable.class);
        when(wheat.getBlockData()).thenReturn(age);
        when(age.getMaximumAge()).thenReturn(7);
        when(age.getAge()).thenReturn(0);
        plugin.onBreak(new BlockBreakEvent(wheat, player));
        assertEquals(0, progress("crop"));
        when(age.getAge()).thenReturn(7);
        plugin.onBreak(new BlockBreakEvent(wheat, player));
        assertEquals(1, progress("crop"));
    }

    @Test void failedDatabaseWriteDoesNotInventCacheProgressAndTheNextBreakCanRetry() throws Exception {
        assertEquals(0, cachedProgress(DIAMONDS));
        sql("CREATE TRIGGER reject_progress BEFORE UPDATE ON player_tasks BEGIN SELECT RAISE(FAIL,'injected write failure'); END");
        plugin.onBreak(new BlockBreakEvent(block(Material.DIAMOND_BLOCK, 1), player));
        assertEquals(0, progress(DIAMONDS));
        assertEquals(0, cachedProgress(DIAMONDS));
        assertTrue(db.getAutoCommit());
        sql("DROP TRIGGER reject_progress");
        plugin.onBreak(new BlockBreakEvent(block(Material.DIAMOND_BLOCK, 2), player));
        assertEquals(1, progress(DIAMONDS));
        assertEquals(1, cachedProgress(DIAMONDS));
    }

    private Block block(Material type, int x) {
        Block block = mock(Block.class);
        when(block.getType()).thenReturn(type);
        when(block.getWorld()).thenReturn(world);
        when(block.getLocation()).thenReturn(new Location(world, x, 64, 0));
        return block;
    }

    private void place(Block block) {
        BlockPlaceEvent event = mock(BlockPlaceEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.getBlockPlaced()).thenReturn(block);
        plugin.onQuestBlockPlace(event);
    }

    private void legacyPlacedMarker(int x, Material type) throws Exception {
        sql("INSERT INTO placed_wood_blocks VALUES('" + worldId + "'," + x + ",64,0,'" + type.name() + "')");
    }

    private void define(YamlConfiguration pool, String id, String type, String target, int amount) {
        String path = "tasks." + id + ".";
        pool.set(path + "name", id); pool.set(path + "type", type);
        pool.set(path + "target", target); pool.set(path + "amount", amount);
    }

    private void definePart(YamlConfiguration pool, String id, String type, String target, int amount) {
        String path = "tasks.combo.combo." + id + ".";
        pool.set(path + "type", type); pool.set(path + "target", target); pool.set(path + "amount", amount);
    }

    private int progress(String id) throws Exception {
        return scalar("SELECT progress FROM player_tasks WHERE task_id='" + id + "'");
    }

    private int cachedProgress(String id) throws Exception {
        Method ensure = DailyQuestsPlugin.class.getDeclaredMethod("ensureTasks", Player.class);
        ensure.setAccessible(true);
        for (Object task : (List<?>) ensure.invoke(plugin, player)) {
            Field taskId = task.getClass().getDeclaredField("id"); taskId.setAccessible(true);
            if (!id.equals(taskId.get(task))) continue;
            Field progress = task.getClass().getDeclaredField("progress"); progress.setAccessible(true);
            return progress.getInt(task);
        }
        throw new AssertionError("Missing assignment: " + id);
    }

    private void reloadProgress() throws Exception {
        Field cache = DailyQuestsPlugin.class.getDeclaredField("cache"); cache.setAccessible(true);
        ((Map<?, ?>) cache.get(plugin)).clear();
        set("questProgressStore", new QuestProgressStore(db, plugin.getLogger()));
    }

    private void set(String name, Object value) throws Exception {
        Field field = DailyQuestsPlugin.class.getDeclaredField(name); field.setAccessible(true); field.set(plugin, value);
    }
    private void sql(String value) throws Exception { try (var s = db.createStatement()) { s.execute(value); } }
    private int scalar(String value) throws Exception {
        try (var s = db.createStatement(); var r = s.executeQuery(value)) { assertTrue(r.next()); return r.getInt(1); }
    }
}
