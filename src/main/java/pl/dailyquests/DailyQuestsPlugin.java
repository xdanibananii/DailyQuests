package pl.dailyquests;

import io.papermc.paper.event.player.PlayerTradeEvent;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
// Used by kelp column progress counting.
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.inventory.meta.SkullMeta;
import com.destroystokyo.paper.profile.PlayerProfile;
import org.bukkit.profile.PlayerTextures;
import org.bukkit.potion.PotionType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class DailyQuestsPlugin extends JavaPlugin implements Listener, CommandExecutor {
    private Connection db;
    private ZoneId zone;
    private final Map<UUID, List<Task>> cache = new ConcurrentHashMap<>();
    private final Map<UUID, String> cacheDay = new ConcurrentHashMap<>();
    private final Map<UUID, Double> movementRemainder = new ConcurrentHashMap<>();
    private final Map<UUID, Double> pigRideRemainder = new ConcurrentHashMap<>();
    private org.bukkit.configuration.file.YamlConfiguration tasksConfig;
    private final Map<UUID, Location> lastWalk = new ConcurrentHashMap<>();
    private final Random random = new Random();
    private final Set<UUID> rerollMode = ConcurrentHashMap.newKeySet();
    private final Map<UUID, PendingMapHint> pendingMapHints = new ConcurrentHashMap<>();
    private static final String TITLE = ChatColor.DARK_GRAY + "Codzienne zadania";
    private CrateSystem crateSystem;
    private QuestNpcSystem npcSystem;
    private CrateNpcSystem crateNpcSystem;
    private CartographerNpcSystem cartographerNpcSystem;
    private FilipNpcSystem filipNpcSystem;
    private SnafNpcSystem snafNpcSystem;
    private GerwantNpcSystem gerwantNpcSystem;

    private record TaskSlot(int slot, String taskId) { }
    private static final class ComboPart { String type,target,label; int amount,progress; }
    private record CampfireFood(Material result, int amount) { }
    private record PendingMapHint(String mapId, long expiresAt) { }

    private static final class Task {
        String id, name, description, type, target, rewardItem, rewardPotionType, rewardPotionName, dimension, difficulty;
        List<ComboPart> comboParts=new ArrayList<>();
        int amount, xp, itemAmount, progress;
        boolean claimed, requiresNether;
    }

    @Override public void onEnable() {
        Set<String> originalTaskIds = new HashSet<>();
        File originalPoolFile = new File(getDataFolder(), "tasks.yml");
        if (originalPoolFile.exists()) {
            org.bukkit.configuration.file.YamlConfiguration originalPool =
                    org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(originalPoolFile);
            ConfigurationSection originalTasks = originalPool.getConfigurationSection("tasks");
            if (originalTasks != null) originalTaskIds.addAll(originalTasks.getKeys(false));
        }
        saveDefaultConfig();
        saveResource("tasks.yml", false);
        File poolMarker = new File(getDataFolder(), "quest-pool-v13.done");
        if (!poolMarker.exists()) {
            mergeDefaultTasks();
            try { poolMarker.createNewFile(); } catch (java.io.IOException ex) { getLogger().warning("Nie zapisano znacznika aktualizacji puli zadan: " + ex.getMessage()); }
        }
        File comboFixMarker = new File(getDataFolder(), "quest-pool-v14.done");
        if (!comboFixMarker.exists() && migrateShepherdCombo()) {
            try { comboFixMarker.createNewFile(); }
            catch (java.io.IOException ex) { getLogger().warning("Nie zapisano znacznika migracji combo v14: " + ex.getMessage()); }
        }
        File taskPoolMarkerV15 = new File(getDataFolder(), "quest-pool-v15.done");
        if (!taskPoolMarkerV15.exists() && migrateTaskPoolV15(originalTaskIds)) {
            try { taskPoolMarkerV15.createNewFile(); }
            catch (java.io.IOException ex) { getLogger().warning("Nie zapisano znacznika migracji puli v15: " + ex.getMessage()); }
        }
        File taskPoolMarkerV16 = new File(getDataFolder(), "quest-pool-v16.done");
        // Naprawa v16 zależy od zakończonej migracji v15, która scala pulę i balansuje nagrody.
        if (taskPoolMarkerV15.exists() && !taskPoolMarkerV16.exists()
                && migrateTaskPoolV16(originalTaskIds)) {
            try { taskPoolMarkerV16.createNewFile(); }
            catch (java.io.IOException ex) { getLogger().warning("Nie zapisano znacznika migracji puli v16: " + ex.getMessage()); }
        }
        File taskPoolMarkerV17 = new File(getDataFolder(), "quest-pool-v17.done");
        if (taskPoolMarkerV16.exists() && !taskPoolMarkerV17.exists()
                && migrateComparatorTaskV17()) {
            try { taskPoolMarkerV17.createNewFile(); }
            catch (java.io.IOException ex) { getLogger().warning("Nie zapisano znacznika migracji puli v17: " + ex.getMessage()); }
        }
        if (getConfig().contains("reset-data-on-next-start")) {
            getConfig().set("reset-data-on-next-start", null);
            saveConfig();
            getLogger().info("Usunięto nieużywaną opcję reset-data-on-next-start z konfiguracji.");
        }
        reloadTaskPool();
        try { zone = ZoneId.of(getConfig().getString("timezone", "Europe/Warsaw")); }
        catch (Exception ex) { zone = ZoneId.systemDefault(); getLogger().warning("Nieprawidlowa strefa czasowa; uzywam strefy serwera."); }
        try {
            if (!getDataFolder().exists()) getDataFolder().mkdirs();
            db = DriverManager.getConnection("jdbc:sqlite:" + new File(getDataFolder(), "dailyquests.db").getAbsolutePath());
            try (Statement pragmas = db.createStatement()) {
                pragmas.execute("PRAGMA journal_mode=WAL");
                pragmas.execute("PRAGMA synchronous=NORMAL");
                pragmas.execute("PRAGMA busy_timeout=1500");
            }
            try (Statement s = db.createStatement()) {
                s.executeUpdate("CREATE TABLE IF NOT EXISTS player_tasks (uuid TEXT NOT NULL, day TEXT NOT NULL, slot INTEGER NOT NULL, task_id TEXT NOT NULL, progress INTEGER NOT NULL DEFAULT 0, claimed INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(uuid,day,slot))");
                s.executeUpdate("CREATE TABLE IF NOT EXISTS player_stats (uuid TEXT PRIMARY KEY, streak INTEGER NOT NULL DEFAULT 0, last_streak_day TEXT NOT NULL DEFAULT '', total_completed INTEGER NOT NULL DEFAULT 0)");
                s.executeUpdate("CREATE TABLE IF NOT EXISTS weekly_tasks (uuid TEXT NOT NULL, week TEXT NOT NULL, progress INTEGER NOT NULL DEFAULT 0, claimed INTEGER NOT NULL DEFAULT 0, challenge_id TEXT NOT NULL DEFAULT '', PRIMARY KEY(uuid,week))");
                try { s.executeUpdate("ALTER TABLE weekly_tasks ADD COLUMN challenge_id TEXT NOT NULL DEFAULT ''"); } catch (SQLException ignored) { }
                s.executeUpdate("CREATE TABLE IF NOT EXISTS quest_placements (uuid TEXT NOT NULL, day TEXT NOT NULL, world TEXT NOT NULL, x INTEGER NOT NULL, y INTEGER NOT NULL, z INTEGER NOT NULL, PRIMARY KEY(uuid,day,world,x,y,z))");
                s.executeUpdate("CREATE TABLE IF NOT EXISTS quest_music_plays (uuid TEXT NOT NULL, day TEXT NOT NULL, disc TEXT NOT NULL, PRIMARY KEY(uuid,day,disc))");
                s.executeUpdate("CREATE TABLE IF NOT EXISTS quest_biome_visits (uuid TEXT NOT NULL, day TEXT NOT NULL, dimension TEXT NOT NULL, biome TEXT NOT NULL, PRIMARY KEY(uuid,day,dimension,biome))");
                s.executeUpdate("CREATE TABLE IF NOT EXISTS task_history (uuid TEXT NOT NULL, task_id TEXT NOT NULL, assigned_day TEXT NOT NULL, PRIMARY KEY(uuid,task_id,assigned_day))");
                s.executeUpdate("INSERT OR IGNORE INTO task_history(uuid,task_id,assigned_day) SELECT uuid,task_id,day FROM player_tasks");
                s.executeUpdate("CREATE TRIGGER IF NOT EXISTS task_history_insert AFTER INSERT ON player_tasks BEGIN INSERT OR IGNORE INTO task_history(uuid,task_id,assigned_day) VALUES(NEW.uuid,NEW.task_id,NEW.day); END");
                s.executeUpdate("CREATE TRIGGER IF NOT EXISTS task_history_update AFTER UPDATE OF task_id ON player_tasks BEGIN INSERT OR IGNORE INTO task_history(uuid,task_id,assigned_day) VALUES(OLD.uuid,OLD.task_id,OLD.day); INSERT OR IGNORE INTO task_history(uuid,task_id,assigned_day) VALUES(NEW.uuid,NEW.task_id,NEW.day); END");
                s.executeUpdate("CREATE TABLE IF NOT EXISTS daily_set_rewards (uuid TEXT NOT NULL, day TEXT NOT NULL, dimension TEXT NOT NULL, PRIMARY KEY(uuid,day,dimension))");
                s.executeUpdate("CREATE TABLE IF NOT EXISTS combo_progress (uuid TEXT NOT NULL, day TEXT NOT NULL, task_id TEXT NOT NULL, part INTEGER NOT NULL, progress INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(uuid,day,task_id,part))");
                s.executeUpdate("CREATE TABLE IF NOT EXISTS placed_wood_blocks (world TEXT NOT NULL, x INTEGER NOT NULL, y INTEGER NOT NULL, z INTEGER NOT NULL, material TEXT NOT NULL, PRIMARY KEY(world,x,y,z))");
                // Never clear player progress during plugin startup or upgrades.
                // Legacy test-reset-v2.done markers are intentionally ignored.
            }
        } catch (SQLException e) { getLogger().severe("Nie mozna otworzyc SQLite: " + e.getMessage()); getServer().getPluginManager().disablePlugin(this); return; }
        Objects.requireNonNull(getCommand("zadania")).setExecutor(this);
        Objects.requireNonNull(getCommand("zadania")).setTabCompleter(this);
        crateSystem = new CrateSystem(this);
        npcSystem = new QuestNpcSystem(this, crateSystem);
        crateNpcSystem = new CrateNpcSystem(this, crateSystem);
        cartographerNpcSystem = new CartographerNpcSystem(this, crateSystem);
        filipNpcSystem = new FilipNpcSystem(this);
        snafNpcSystem = new SnafNpcSystem(this);
        gerwantNpcSystem = new GerwantNpcSystem(this, crateSystem);
        getServer().getPluginManager().registerEvents(npcSystem, this);
        getServer().getPluginManager().registerEvents(crateNpcSystem, this);
        getServer().getPluginManager().registerEvents(cartographerNpcSystem, this);
        getServer().getPluginManager().registerEvents(filipNpcSystem, this);
        getServer().getPluginManager().registerEvents(snafNpcSystem, this);
        getServer().getPluginManager().registerEvents(gerwantNpcSystem, this);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(crateSystem, this);
        for (Player p : Bukkit.getOnlinePlayers()) ensureTasks(p);
        getLogger().info("DailyQuests wlaczony.");
    }

    @Override public void onDisable() {
        if (crateSystem != null) crateSystem.close();
        if (db != null) try { db.close(); } catch (SQLException ignored) {}
    }

    private void mergeDefaultTasks() {
        File poolFile = new File(getDataFolder(), "tasks.yml");
        org.bukkit.configuration.file.YamlConfiguration current = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(poolFile);
        org.bukkit.configuration.file.YamlConfiguration defaults;
        try (InputStreamReader reader = new InputStreamReader(Objects.requireNonNull(getResource("tasks.yml")), StandardCharsets.UTF_8)) {
            defaults = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(reader);
        } catch (Exception ex) {
            getLogger().warning("Nie udało się wczytać domyślnej puli zadań: " + ex.getMessage());
            return;
        }
        ConfigurationSection defaultTasks = defaults.getConfigurationSection("tasks");
        if (defaultTasks == null) return;
        ConfigurationSection currentTasks = current.getConfigurationSection("tasks");
        if (currentTasks == null) currentTasks = current.createSection("tasks");
        // Remove the requested prismarine-family quests from existing server pools as well.
        // Cleanup low-value filler tasks from existing server pools (v13).
        int removedPrismarine = 0;
        int removedFiller = 0;
        int removedDeepslate = 0;
        Set<String> fillerTaskIds = Set.of("walk_500", "walk_750", "break_granite", "break_diorite", "break_andesite", "break_gravel", "break_sand", "break_snow", "break_dead_bush", "break_fern", "break_moss", "break_brown_mushroom", "break_red_mushroom", "break_lily_pad", "break_vine", "break_seagrass", "break_kelp", "easy_craft_ladders", "easy_craft_signs", "easy_craft_boat", "craft_trapdoor", "craft_painting", "craft_composter", "craft_loom", "craft_stonecutter", "eat_cookie", "eat_melon_slice", "eat_dried_kelp", "kill_pig", "kill_cow", "kill_sheep", "kill_chicken", "kill_bat");
        for (String id : new ArrayList<>(currentTasks.getKeys(false))) {
            ConfigurationSection existing = currentTasks.getConfigurationSection(id);
            if (existing == null) continue;
            String target = existing.getString("target", "");
            String reward = existing.getString("reward-item", "");
            String description = existing.getString("description", "");
            if (fillerTaskIds.contains(id)) { currentTasks.set(id, null); removedFiller++; continue; }
            if (target.toUpperCase(Locale.ROOT).startsWith("DEEPSLATE")
                    || id.toLowerCase(Locale.ROOT).contains("deepslate")
                    || description.toLowerCase(Locale.ROOT).contains("łupk")) {
                currentTasks.set(id, null);
                removedDeepslate++;
                continue;
            }
            if (id.toLowerCase(Locale.ROOT).contains("prismarine")
                    || target.toUpperCase(Locale.ROOT).contains("PRISMARINE")
                    || reward.toUpperCase(Locale.ROOT).contains("PRISMARINE")) {
                currentTasks.set(id, null);
                removedPrismarine++;
            }
        }
        int added = 0;
        for (String id : defaultTasks.getKeys(false)) {
            ConfigurationSection defaultsForTask = defaultTasks.getConfigurationSection(id);
            ConfigurationSection existingTask = currentTasks.getConfigurationSection(id);
            if (existingTask == null) {
                currentTasks.set(id, defaultsForTask.getValues(true));
                added++;
            } else {
                for (String key : defaultsForTask.getKeys(false)) {
                    if (!existingTask.contains(key)) {
                        existingTask.set(key, defaultsForTask.get(key));
                        added++;
                    }
                }
            }
        }
        try {
            current.save(poolFile);
        } catch (java.io.IOException ex) {
            getLogger().warning("Nie udało się zapisać puli zadań: " + ex.getMessage());
        }
    }

    private boolean migrateShepherdCombo() {
        File poolFile = new File(getDataFolder(), "tasks.yml");
        org.bukkit.configuration.file.YamlConfiguration current =
                org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(poolFile);
        ConfigurationSection part = current.getConfigurationSection("tasks.combo_shepherd.combo.shear");
        if (part == null) {
            getLogger().warning("Migracja combo v14: nie znaleziono tasks.combo_shepherd.combo.shear; ponowię przy kolejnym uruchomieniu.");
            return false;
        }
        String type = part.getString("type", "").toUpperCase(Locale.ROOT);
        String target = part.getString("target", "").toUpperCase(Locale.ROOT);
        if ("BREAK".equals(type) && "WHITE_WOOL".equals(target)) {
            part.set("type", "SHEAR");
            try {
                current.save(poolFile);
                return true;
            } catch (java.io.IOException ex) {
                getLogger().warning("Nie udało się zapisać migracji combo v14: " + ex.getMessage());
                return false;
            }
        }
        // Keep customized objectives intact; the default broken objective is migrated only once.
        return true;
    }

    private boolean migrateTaskPoolV15(Set<String> existingTaskIds) {
        File poolFile = new File(getDataFolder(), "tasks.yml");
        mergeDefaultTasks();
        org.bukkit.configuration.file.YamlConfiguration current =
                org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(poolFile);
        org.bukkit.configuration.file.YamlConfiguration defaults;
        try (InputStreamReader reader = new InputStreamReader(
                Objects.requireNonNull(getResource("tasks.yml")), StandardCharsets.UTF_8)) {
            defaults = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(reader);
        } catch (Exception ex) {
            getLogger().warning("Migracja puli v15: nie udało się wczytać domyślnej puli: " + ex.getMessage());
            return false;
        }
        ConfigurationSection currentTasks = current.getConfigurationSection("tasks");
        ConfigurationSection defaultTasks = defaults.getConfigurationSection("tasks");
        if (currentTasks == null || defaultTasks == null) return false;
        currentTasks.set("end_dragon_breath_craft", null);
        int removedDeepslate = 0;
        int removedInvalidPiglin = 0;
        for (String id : new ArrayList<>(currentTasks.getKeys(false))) {
            ConfigurationSection task = currentTasks.getConfigurationSection(id);
            if (task == null) continue;
            String target = task.getString("target", "");
            String type = task.getString("type", "");
            String description = task.getString("description", "");
            ConfigurationSection combo = task.getConfigurationSection("combo");
            boolean invalidPiglinBreak = "BREAK".equalsIgnoreCase(type)
                    && "PIGLIN".equalsIgnoreCase(target);
            if (combo != null) {
                for (String partId : combo.getKeys(false)) {
                    ConfigurationSection part = combo.getConfigurationSection(partId);
                    if (part != null && "BREAK".equalsIgnoreCase(part.getString("type", ""))
                            && "PIGLIN".equalsIgnoreCase(part.getString("target", ""))) {
                        invalidPiglinBreak = true;
                        break;
                    }
                }
            }
            if (invalidPiglinBreak) {
                currentTasks.set(id, null);
                removedInvalidPiglin++;
                continue;
            }
            if (target.toUpperCase(Locale.ROOT).startsWith("DEEPSLATE")
                    || id.toLowerCase(Locale.ROOT).contains("deepslate")
                    || description.toLowerCase(Locale.ROOT).contains("łupk")) {
                currentTasks.set(id, null);
                removedDeepslate++;
            }
        }
        for (String id : List.of("nether_walk", "nether_brew", "end_chorus")) {
            ConfigurationSection source = defaultTasks.getConfigurationSection(id);
            ConfigurationSection destination = currentTasks.getConfigurationSection(id);
            if (source == null || destination == null) continue;
            for (String key : List.of("name", "description", "type", "target", "reward-item",
                    "reward-potion", "reward-potion-name")) {
                if (source.contains(key)) destination.set(key, source.get(key));
            }
        }
        for (String id : List.of("break_turtle_egg", "break_campfire", "break_bookshelf",
                "break_beehive", "break_oak_leaves", "break_glow_lichen",
                "break_honeycomb_block", "medium_farm_melon", "hard_collect_amethyst", "end_dragon_head",
                "break_clay", "break_ice", "break_cobweb", "break_melon", "break_sculk",
                "break_glass", "nether_glowstone", "nether_gold_block", "mid_sculk_sensors")) {
            ConfigurationSection source = defaultTasks.getConfigurationSection(id);
            ConfigurationSection destination = currentTasks.getConfigurationSection(id);
            if (source != null && destination != null && source.contains("description")) {
                destination.set("description", source.getString("description"));
            }
        }
        for (String id : currentTasks.getKeys(false)) {
            ConfigurationSection task = currentTasks.getConfigurationSection(id);
            if (task != null && "THE_END".equalsIgnoreCase(task.getString("dimension", ""))) {
                task.set("requires-nether", null);
            }
        }
        int boostedRewards = 0;
        if (!existingTaskIds.isEmpty()) {
            for (String id : existingTaskIds) {
                ConfigurationSection task = currentTasks.getConfigurationSection(id);
                if (task == null || !defaultTasks.isConfigurationSection(id)) continue;
                if (task.contains("reward-xp")) {
                    int oldXp = Math.max(0, task.getInt("reward-xp"));
                    task.set("reward-xp", (int) (Math.round((oldXp * 1.10) / 10.0) * 10));
                }
                if (task.contains("reward-item-amount")) {
                    int oldAmount = Math.max(1, task.getInt("reward-item-amount"));
                    task.set("reward-item-amount", Math.max(oldAmount, (int) Math.round(oldAmount * 1.15)));
                }
                boostedRewards++;
            }
        }
        try {
            current.save(poolFile);
            return true;
        } catch (java.io.IOException ex) {
            getLogger().warning("Nie udało się zapisać migracji puli v15: " + ex.getMessage());
            return false;
        }
    }


    /**
     * Naprawia 15 wpisów puli, do których w poprzedniej wersji zostały wklejone
     * pola usuniętych zadań. Nie dotyka postępów graczy zapisanych w bazie.
     */
    private boolean migrateTaskPoolV16(Set<String> existingTaskIds) {
        File poolFile = new File(getDataFolder(), "tasks.yml");
        org.bukkit.configuration.file.YamlConfiguration current =
                org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(poolFile);
        org.bukkit.configuration.file.YamlConfiguration defaults;
        try (InputStreamReader reader = new InputStreamReader(
                Objects.requireNonNull(getResource("tasks.yml")), StandardCharsets.UTF_8)) {
            defaults = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(reader);
        } catch (Exception ex) {
            getLogger().warning("Migracja puli v16: nie udało się wczytać domyślnej puli: " + ex.getMessage());
            return false;
        }
        ConfigurationSection currentTasks = current.getConfigurationSection("tasks");
        ConfigurationSection defaultTasks = defaults.getConfigurationSection("tasks");
        if (currentTasks == null || defaultTasks == null) return false;

        List<String> repairIds = List.of(
                "walk_1000", "anvil_repairs", "break_lapis", "break_clay", "break_cobweb",
                "kill_magma_cube", "break_cherry", "kill_zombie_villager", "eat_suspicious_stew",
                "kill_bee", "craft_crossbow", "craft_chest_minecart", "eat_pumpkin_pie",
                "breed_bees", "easy_harvest_wheat"
        );
        int repaired = 0;
        for (String id : repairIds) {
            ConfigurationSection source = defaultTasks.getConfigurationSection(id);
            if (source == null) {
                getLogger().warning("Migracja puli v16: brak wzorcowego zadania " + id + " w zasobach pluginu.");
                return false;
            }
            ConfigurationSection destination = currentTasks.getConfigurationSection(id);
            if (destination == null) destination = currentTasks.createSection(id);
            for (String key : new HashSet<>(destination.getKeys(false))) destination.set(key, null);
            for (String key : source.getKeys(false)) destination.set(key, source.get(key));

            // Zachowaj balans nagród wprowadzony migracją v15 na istniejących serwerach.
            if (existingTaskIds.contains(id)) {
                if (source.contains("reward-xp")) {
                    int xp = Math.max(0, source.getInt("reward-xp"));
                    destination.set("reward-xp", (int) (Math.round((xp * 1.10) / 10.0) * 10));
                }
                if (source.contains("reward-item-amount")) {
                    int amount = Math.max(1, source.getInt("reward-item-amount"));
                    destination.set("reward-item-amount", Math.max(amount, (int) Math.round(amount * 1.15)));
                }
            }
            repaired++;
        }
        try {
            current.save(poolFile);
            return true;
        } catch (java.io.IOException ex) {
            getLogger().warning("Nie udało się zapisać migracji puli v16: " + ex.getMessage());
            return false;
        }
    }


        /**
     * Naprawia błędny identyfikator materiału w domyślnym zadaniu komparatorów.
     * Zmienia wyłącznie znaną, błędną wartość; nie nadpisuje własnych konfiguracji.
     */
    private boolean migrateComparatorTaskV17() {
        File poolFile = new File(getDataFolder(), "tasks.yml");
        org.bukkit.configuration.file.YamlConfiguration current =
                org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(poolFile);
        ConfigurationSection task = current.getConfigurationSection("tasks.mid_comparator");
        if (task == null || !"REDSTONE_COMPARATOR".equalsIgnoreCase(task.getString("target", ""))) {
            return true;
        }
        task.set("target", "COMPARATOR");
        try {
            current.save(poolFile);
            return true;
        } catch (java.io.IOException ex) {
            getLogger().warning("Nie udało się naprawić celu zadania komparatorów: " + ex.getMessage());
            return false;
        }
    }

    Connection database() { return db; }

    private String today() { return LocalDate.now(zone).toString(); }
    private void reloadTaskPool() {
        File file = new File(getDataFolder(), "tasks.yml");
        tasksConfig = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file);
    }

    private ConfigurationSection pool() {
        if (tasksConfig == null) reloadTaskPool();
        return tasksConfig.getConfigurationSection("tasks");
    }

    private int requiredTaskCount() {
        return 5 + (isDimensionEnabled("NETHER") ? 3 : 0)
                + (isDimensionEnabled("THE_END") ? 3 : 0);
    }

    private List<Task> ensureTasks(Player p) {
        String day = today();
        UUID uuid = p.getUniqueId();
        boolean netherEnabled = isDimensionEnabled("NETHER");
        boolean endEnabled = isDimensionEnabled("THE_END");
        int requiredBase = 5;
        int requiredNether = netherEnabled ? 3 : 0;
        int requiredEnd = endEnabled ? 3 : 0;
        int requiredTotal = requiredBase + requiredNether + requiredEnd;

        List<Task> cached = cache.get(uuid);
        if (cached != null && cached.size() == requiredTotal && day.equals(cacheDay.get(uuid))
                && cached.stream().allMatch(this::isTaskEnabled)) return cached;

        List<Task> base = new ArrayList<>();
        List<Task> nether = new ArrayList<>();
        List<Task> end = new ArrayList<>();
        try (PreparedStatement query = db.prepareStatement(
                "SELECT task_id,progress,claimed FROM player_tasks WHERE uuid=? AND day=? ORDER BY slot")) {
            query.setString(1, uuid.toString());
            query.setString(2, day);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    Task task = loadTask(rows.getString(1));
                    if (task == null || !isTaskEnabled(task)) continue;
                    task.progress = rows.getInt(2);
                    task.claimed = rows.getInt(3) == 1;
                    loadComboProgress(uuid, task);
                    List<Task> destination;
                    int limit;
                    if (task.dimension.equals("NETHER")) {
                        destination = nether;
                        limit = requiredNether;
                    } else if (task.dimension.equals("THE_END")) {
                        destination = end;
                        limit = requiredEnd;
                    } else {
                        destination = base;
                        limit = requiredBase;
                    }
                    if (destination.size() < limit) destination.add(task);
                }
            }
        } catch (SQLException ex) {
            getLogger().warning(ex.getMessage());
            return List.of();
        }

        Set<String> assignedToday = tasksAssignedRecently(uuid);
        if (assignedToday == null) { List<Task> existing = new ArrayList<>(base); existing.addAll(nether); existing.addAll(end); return existing; }
        for (Task task : base) {
            assignedToday.add(task.id);
            recordTaskHistory(uuid, task.id, day);
        }
        for (Task task : nether) {
            assignedToday.add(task.id);
            recordTaskHistory(uuid, task.id, day);
        }
        for (Task task : end) {
            assignedToday.add(task.id);
            recordTaskHistory(uuid, task.id, day);
        }

        ConfigurationSection section = pool();
        if (section == null || section.getKeys(false).isEmpty()) return combineTasks(base, nether, end);

        List<Task> baseCandidates = new ArrayList<>();
        List<Task> netherCandidates = new ArrayList<>();
        List<Task> endCandidates = new ArrayList<>();
        Set<String> recentObjectives = recentObjectiveKeys(assignedToday);
        for (String id : section.getKeys(false)) {
            if (assignedToday.contains(id)) continue;
            Task candidate = loadTask(id);
            if (candidate == null || !isTaskEnabled(candidate) || recentObjectives.contains(objectiveKey(candidate))) continue;
            if (candidate.dimension.equals("NETHER")) {
                if (netherEnabled) netherCandidates.add(candidate);
            } else if (candidate.dimension.equals("THE_END")) {
                if (endEnabled) endCandidates.add(candidate);
            } else {
                baseCandidates.add(candidate);
            }
        }
        Collections.shuffle(baseCandidates);
        Collections.shuffle(netherCandidates);
        Collections.shuffle(endCandidates);
        for (List<Task> candidates : List.of(baseCandidates, netherCandidates, endCandidates)) {
            Set<String> unique = new HashSet<>();
            candidates.removeIf(task -> !unique.add(objectiveKey(task)));
        }
        base.addAll(selectDailyBaseTasks(baseCandidates, base, requiredBase));
        while (nether.size() < requiredNether && !netherCandidates.isEmpty())
            nether.add(takeDiverseTask(netherCandidates, nether, List.of()));
        while (end.size() < requiredEnd && !endCandidates.isEmpty())
            end.add(takeDiverseTask(endCandidates, end, List.of()));

        List<Task> result = combineTasks(base, nether, end);
        try {
            db.setAutoCommit(false);
            try (PreparedStatement insert = db.prepareStatement(
                    "INSERT INTO player_tasks(uuid,day,slot,task_id,progress,claimed) SELECT ?,?,COALESCE(MAX(slot),-1)+1,?,?,? FROM player_tasks WHERE uuid=? AND day=? HAVING NOT EXISTS (SELECT 1 FROM player_tasks WHERE uuid=? AND day=? AND task_id=?)")) {
                for (Task task : result) {
                    insert.setString(1, uuid.toString()); insert.setString(2, day);
                    insert.setString(3, task.id); insert.setInt(4, task.progress); insert.setInt(5, task.claimed ? 1 : 0);
                    insert.setString(6, uuid.toString()); insert.setString(7, day);
                    insert.setString(8, uuid.toString()); insert.setString(9, day); insert.setString(10, task.id);
                    insert.executeUpdate();
                }
            }
            db.commit();
        } catch (SQLException ex) {
            try { db.rollback(); } catch (SQLException rollback) { getLogger().severe(rollback.getMessage()); }
            getLogger().warning("Nie udało się przydzielić zadań: " + ex.getMessage());
            return List.of();
        } finally {
            try { db.setAutoCommit(true); } catch (SQLException ex) { getLogger().severe(ex.getMessage()); }
        }
        cache.put(uuid, result);
        cacheDay.put(uuid, day);
        return result;
    }

    private String objectiveKey(Task task) {
        if (!"COMBO".equals(task.type)) return task.dimension + ":" + task.type + ":" + task.target;
        List<String> parts = new ArrayList<>();
        for (ComboPart part : task.comboParts) parts.add(part.type + ":" + part.target);
        Collections.sort(parts);
        return task.dimension + ":COMBO:" + String.join("|", parts);
    }

    private Set<String> recentObjectiveKeys(Set<String> ids) {
        Set<String> keys = new HashSet<>();
        for (String id : ids) {
            Task task = loadTask(id);
            if (task != null) keys.add(objectiveKey(task));
        }
        return keys;
    }

    private String questCategory(Task task) {
        return switch (task.type) {
            case "BREAK" -> "gathering";
            case "KILL" -> "combat";
            case "CRAFT", "SMELT", "ANVIL", "ENCHANT", "BREW" -> "workshop";
            case "WALK", "SWIM", "RIDE", "BOAT", "GLIDE", "BIOME" -> "travel";
            case "PLANT", "BREED", "SHEAR" -> "farm";
            case "EAT", "FISH" -> "food";
            case "PLACE" -> "building";
            case "BRUSH", "MUSIC", "TRADE", "SLEEP" -> "activities";
            default -> task.type;
        };
    }

    private Task takeDiverseTask(List<Task> candidates, List<Task> existing, List<Task> selected) {
        Map<String, Integer> counts = new HashMap<>();
        for (Task task : existing) counts.merge(questCategory(task), 1, Integer::sum);
        for (Task task : selected) counts.merge(questCategory(task), 1, Integer::sum);
        int best = 0;
        for (int i = 1; i < candidates.size(); i++) {
            if (counts.getOrDefault(questCategory(candidates.get(i)), 0)
                    < counts.getOrDefault(questCategory(candidates.get(best)), 0)) best = i;
        }
        return candidates.remove(best);
    }

    private List<Task> selectDailyBaseTasks(List<Task> candidates, List<Task> existing, int required) {
        Map<String, List<Task>> byDifficulty = new HashMap<>();
        for (String difficulty : List.of("EASY", "MEDIUM", "HARD")) {
            byDifficulty.put(difficulty, new ArrayList<>());
        }
        for (Task task : candidates) {
            byDifficulty.computeIfAbsent(task.difficulty, ignored -> new ArrayList<>()).add(task);
        }
        for (List<Task> group : byDifficulty.values()) Collections.shuffle(group);

        List<Task> selected = new ArrayList<>(5);
        List<String> desired = new ArrayList<>(List.of("EASY", "EASY", "MEDIUM", "MEDIUM", "HARD"));
        for (Task task : existing) desired.remove(task.difficulty);
        for (String difficulty : desired) {
            if (existing.size() + selected.size() >= required) break;
            List<Task> group = byDifficulty.get(difficulty);
            if (group != null && !group.isEmpty()) selected.add(takeDiverseTask(group, existing, selected));
        }

        // If a customized pool lacks one tier, fill the remaining slots from any available tier.
        List<Task> fallback = new ArrayList<>();
        for (List<Task> group : byDifficulty.values()) fallback.addAll(group);
        Collections.shuffle(fallback);
        while (existing.size() + selected.size() < required && !fallback.isEmpty()) selected.add(takeDiverseTask(fallback, existing, selected));

        if (existing.size() + selected.size() < required) {
            getLogger().warning("Pula zadań Overworld zawiera mniej niż 5 dostępnych zadań; przydzielono "
                    + selected.size() + ".");
        }
        return selected;
    }

    private List<Task> combineTasks(List<Task> base, List<Task> nether, List<Task> end) {
        List<Task> result = new ArrayList<>(base);
        result.addAll(nether);
        result.addAll(end);
        return result;
    }

        private Task loadTask(String id) {
        ConfigurationSection s=pool(); if(s==null || !s.isConfigurationSection(id)) return null;
        ConfigurationSection c=s.getConfigurationSection(id); Task t=new Task();
        t.id=id;t.name=color(c.getString("name",id));t.description=color(c.getString("description",""));
        t.type=c.getString("type","").toUpperCase(Locale.ROOT);t.target=c.getString("target","ANY").toUpperCase(Locale.ROOT);t.dimension=c.getString("dimension","OVERWORLD").toUpperCase(Locale.ROOT);t.difficulty=c.getString("difficulty","MEDIUM").toUpperCase(Locale.ROOT);
        t.amount=Math.max(1,c.getInt("amount",1));t.xp=Math.max(0,c.getInt("reward-xp",0));
        t.rewardItem=c.getString("reward-item","").toUpperCase(Locale.ROOT);
        t.rewardPotionType=c.getString("reward-potion","SWIFTNESS").toUpperCase(Locale.ROOT);
        t.rewardPotionName=color(c.getString("reward-potion-name","&bMikstura szybkości"));
        t.itemAmount=Math.max(1,c.getInt("reward-item-amount",1));t.requiresNether=c.getBoolean("requires-nether",false);
        if(t.type.equals("COMBO")) {
            ConfigurationSection parts=c.getConfigurationSection("combo");
            if(parts!=null) for(String key:parts.getKeys(false)) {
                ConfigurationSection part=parts.getConfigurationSection(key); if(part==null)continue;
                ComboPart cp=new ComboPart(); cp.type=part.getString("type","").toUpperCase(Locale.ROOT);
                cp.target=part.getString("target","ANY").toUpperCase(Locale.ROOT); cp.label=color(part.getString("label",cp.type));
                cp.amount=Math.max(1,part.getInt("amount",1)); t.comboParts.add(cp);
            }
            t.amount=Math.max(1,t.comboParts.size());
        }
        return t;
    }

    private String color(String s){return ChatColor.translateAlternateColorCodes('&',s==null?"":s);}
    private boolean save(UUID uuid,int slot,Task t) {
        try(PreparedStatement p=db.prepareStatement("UPDATE player_tasks SET progress=?,claimed=? WHERE uuid=? AND day=? AND task_id=?")){
            p.setInt(1,t.progress);p.setInt(2,t.claimed?1:0);p.setString(3,uuid.toString());p.setString(4,today());p.setString(5,t.id);
            return p.executeUpdate()==1;
        }catch(SQLException e){getLogger().warning("Blad zapisu zadania: "+e.getMessage());return false;}
    }
    private Set<String> tasksAssignedRecently(UUID uuid) {
        Set<String> assigned = new HashSet<>();
        try (PreparedStatement query = db.prepareStatement(
                "SELECT DISTINCT task_id FROM task_history WHERE uuid=? AND assigned_day>=date(?, '-7 days')")) {
            query.setString(1, uuid.toString());
            query.setString(2, today());
            try (ResultSet result = query.executeQuery()) {
                while (result.next()) assigned.add(result.getString(1));
            }
        } catch (SQLException ex) {
            getLogger().warning("Nie udało się odczytać siedmiodniowej historii zadań: " + ex.getMessage());
            return null;
        }
        return assigned;
    }

    private void recordTaskHistory(UUID uuid, String taskId, String day) {
        try (PreparedStatement history = db.prepareStatement(
                "INSERT OR IGNORE INTO task_history(uuid,task_id,assigned_day) VALUES(?,?,?)")) {
            history.setString(1, uuid.toString());
            history.setString(2, taskId);
            history.setString(3, day);
            history.executeUpdate();
        } catch (SQLException ex) {
            getLogger().warning("Nie udało się zapisać historii zadania: " + ex.getMessage());
        }
    }

    private void loadComboProgress(UUID uuid,Task task) {
        if(task.comboParts.isEmpty())return;
        try(PreparedStatement q=db.prepareStatement("SELECT part,progress FROM combo_progress WHERE uuid=? AND day=? AND task_id=?")) {
            q.setString(1,uuid.toString());q.setString(2,today());q.setString(3,task.id);
            try(ResultSet rs=q.executeQuery()) { while(rs.next()) { int idx=rs.getInt(1); if(idx>=0&&idx<task.comboParts.size())task.comboParts.get(idx).progress=rs.getInt(2); } }
        } catch(SQLException ex){getLogger().warning("Nie udało się odczytać postępu combo: "+ex.getMessage());}
        task.progress=(int)task.comboParts.stream().filter(part->part.progress>=part.amount).count();
    }
    private void saveComboProgress(UUID uuid,Task task,int partIndex) {
        ComboPart part=task.comboParts.get(partIndex);
        try(PreparedStatement p=db.prepareStatement("INSERT OR REPLACE INTO combo_progress(uuid,day,task_id,part,progress) VALUES(?,?,?,?,?)")) {
            p.setString(1,uuid.toString());p.setString(2,today());p.setString(3,task.id);p.setInt(4,partIndex);p.setInt(5,part.progress);p.executeUpdate();
        } catch(SQLException ex){getLogger().warning("Nie udało się zapisać postępu combo: "+ex.getMessage());}
    }
    private boolean needsQuestEvent(Player player, Task task, String type, String target) {
        if (task.claimed || task.progress >= task.amount || !dimensionMatches(task, player.getWorld())) return false;
        if ("COMBO".equals(task.type)) return task.comboParts.stream().anyMatch(part ->
                part.progress < part.amount && part.type.equals(type) && (part.target.equals("ANY") || part.target.equals(target)));
        return task.type.equals(type) && (task.target.equals("ANY") || task.target.equals(target));
    }

    private void updateEvent(Player p,Task t,String type,String target,int delta) {
        if(t.type.equals("COMBO")) { updateCombo(p,t,type,target,delta); return; }
        if(t.type.equals(type)&&(t.target.equals("ANY")||t.target.equals(target)||(t.target.equals("KELP_PLANT")&&target.equals("KELP")))) update(p,t,delta);
    }
    private void updateCombo(Player p,Task t,String type,String target,int delta) {
        if(delta<=0||t.claimed||t.progress>=t.amount||!dimensionMatches(t,p.getWorld()))return;
        List<Task> list=cache.get(p.getUniqueId()); if(list==null)list=ensureTasks(p);
        for(int i=0;i<list.size();i++)if(list.get(i).id.equals(t.id)) {
            Task actual=list.get(i);int before=actual.progress;
            for(int k=0;k<actual.comboParts.size();k++) {
                ComboPart part=actual.comboParts.get(k);
                if(part.type.equals(type)&&(part.target.equals("ANY")||part.target.equals(target))&&part.progress<part.amount) {
                    part.progress=Math.min(part.amount,part.progress+delta);saveComboProgress(p.getUniqueId(),actual,k);
                }
            }
            actual.progress=(int)actual.comboParts.stream().filter(part->part.progress>=part.amount).count();
            save(p.getUniqueId(),i,actual);
            if(before<actual.amount&&actual.progress>=actual.amount)announceCompleted(p,actual);
            break;
        }
    }
    private void update(Player p,Task t,int delta) {
        if(delta<=0 || !dimensionMatches(t,p.getWorld()))return;
        List<Task> list=cache.get(p.getUniqueId());
        if(list==null) list=ensureTasks(p);
        for(int i=0;i<list.size();i++) if(list.get(i).id.equals(t.id)){
            Task actual=list.get(i); if(actual.claimed || actual.progress>=actual.amount)return;
            int before=actual.progress;
            actual.progress=Math.min(actual.amount,actual.progress+delta);
            save(p.getUniqueId(),i,actual);
            if(before<actual.amount && actual.progress>=actual.amount)announceCompleted(p,actual);
            break;
        }
    }

    private void announceCompleted(Player p,Task actual) {
        ChatColor difficultyColor = switch (actual.difficulty) { case "EASY" -> ChatColor.GREEN; case "HARD" -> ChatColor.RED; default -> ChatColor.YELLOW; };
        Component announcement = Component.text("★ ", NamedTextColor.GOLD)
                .append(Component.text(p.getName(), NamedTextColor.WHITE))
                .append(Component.text(" ukończył zadanie ", NamedTextColor.GRAY))
                .append(LegacyComponentSerializer.legacySection().deserialize(difficultyColor + actual.name)
                        .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(
                                LegacyComponentSerializer.legacySection().deserialize(actual.description==null||actual.description.isBlank()?"Brak opisu zadania.":actual.description))));
        Bukkit.broadcast(announcement);
    }
    private void rerollAll(CommandSender sender) {
        String day=today();
        // Preserve every task already assigned today, including for offline players.
        try (PreparedStatement existing=db.prepareStatement("SELECT uuid,task_id FROM player_tasks WHERE day=?")) {
            existing.setString(1,day);
            try(ResultSet rows=existing.executeQuery()) {
                while(rows.next()) {
                    try(PreparedStatement history=db.prepareStatement(
                            "INSERT OR IGNORE INTO task_history(uuid,task_id,assigned_day) VALUES(?,?,?)")) {
                        history.setString(1,rows.getString(1));
                        history.setString(2,rows.getString(2));
                        history.setString(3,day);
                        history.executeUpdate();
                    }
                }
            }
        } catch(SQLException ex) {
            sender.sendMessage(ChatColor.RED+"Nie udalo sie zabezpieczyc historii zadan: "+ex.getMessage());
            getLogger().warning("Blad zapisu historii przed /dq roll: "+ex.getMessage());
            return;
        }
        try (PreparedStatement st=db.prepareStatement("DELETE FROM player_tasks WHERE day=?")) {
            st.setString(1,day);
            st.executeUpdate();
        } catch (SQLException ex) {
            sender.sendMessage(ChatColor.RED+"Nie udalo sie przerolowac zadan: "+ex.getMessage());
            getLogger().warning("Blad /dq roll: "+ex.getMessage());
            return;
        }
        cache.clear();
        for (Player online : Bukkit.getOnlinePlayers()) {
            List<Task> newTasks=ensureTasks(online);
            online.sendMessage(ChatColor.GOLD+"★ "+ChatColor.YELLOW+"Administrator wylosowal nowe zadania dzienne!");
            online.sendMessage(ChatColor.GRAY+"Twoj dotychczasowy postep zostal wyzerowany. Otworz "+ChatColor.YELLOW+"/zadania");
            if (TITLE.equals(online.getOpenInventory().getTitle())) open(online);
        }
        sender.sendMessage(ChatColor.GREEN+"Przerolowano zadania dla wszystkich graczy. Usunieto tez dzisiejszy postep graczy offline.");
    }

    private void showHelp(CommandSender sender) {
        sender.sendMessage(ChatColor.GOLD + "━━ DAILYQUESTS — POMOC ━━");
        sender.sendMessage(ChatColor.YELLOW + "/dailyquest" + ChatColor.GRAY + " — wyświetla tę listę komend");
        sender.sendMessage(ChatColor.YELLOW + "/zadania" + ChatColor.GRAY + " — otwiera codzienne zadania");
        sender.sendMessage(ChatColor.YELLOW + "/dq weekly" + ChatColor.GRAY + " — pokazuje wyzwanie tygodnia i postęp");
        sender.sendMessage(ChatColor.YELLOW + "/dq top" + ChatColor.GRAY + " — wyświetla ranking graczy");
        sender.sendMessage(ChatColor.YELLOW + "/dq gwiazdki" + ChatColor.GRAY + " — sprawdza własne saldo gwiazdek");
        sender.sendMessage(ChatColor.YELLOW + "/dq mapa pomoc" + ChatColor.GRAY + " — prosi Krzusława o wskazówkę do najbliższej skrzyni (5 poziomów XP)");
        sender.sendMessage(ChatColor.YELLOW + "/dq mapa potwierdz" + ChatColor.GRAY + " — potwierdza zakup wskazówki");
        sender.sendMessage(ChatColor.GRAY + "Kontrakty dzienne znajdziesz u Michaiła Łomonosowa.");
        sender.sendMessage(ChatColor.GRAY + "Losowanie nagród za gwiazdki znajdziesz u Strażnika Skarbca.");
        sender.sendMessage(ChatColor.GRAY + "Mapy skarbów i wyprawy znajdziesz u Krzusława Wędrownego.");
        sender.sendMessage(ChatColor.GRAY + "Wspólny magazyn znajdziesz u Filipa Sznupacza.");
        sender.sendMessage(ChatColor.GRAY + "Dzienną porcję zupy odbierzesz u Snafa.");
        if (sender.hasPermission("dailyquests.admin")) {
            sender.sendMessage(ChatColor.DARK_AQUA + "━━ KOMENDY ADMINISTRATORA ━━");
            sender.sendMessage(ChatColor.YELLOW + "/dq npc quest [postaw|usun|tp|rename <nazwa>]" + ChatColor.GRAY + " — zarządzanie Michaiłem");
            sender.sendMessage(ChatColor.YELLOW + "/dq npc skarbiec [postaw|usun|tp|rename <nazwa>]" + ChatColor.GRAY + " — zarządzanie Strażnikiem Skarbca");
            sender.sendMessage(ChatColor.YELLOW + "/dq npc kartograf [postaw|usun|tp|rename <nazwa>]" + ChatColor.GRAY + " — zarządzanie Krzusławem Wędrownym");
            sender.sendMessage(ChatColor.YELLOW + "/dq kartograf list" + ChatColor.GRAY + " — lista aktywnych map; kliknij współrzędne, aby się teleportować");
            sender.sendMessage(ChatColor.YELLOW + "/dq kartograf wyczysc" + ChatColor.GRAY + " — czyści wpisy aktywnych map (wymaga potwierdzenia)");
            sender.sendMessage(ChatColor.YELLOW + "/dq npc filip [postaw|usun|tp|rename <nazwa>]" + ChatColor.GRAY + " — zarządzanie Filipem Sznupaczem");
            sender.sendMessage(ChatColor.YELLOW + "/dq npc snaf [postaw|usun|tp|rename <nazwa>]" + ChatColor.GRAY + " — zarządzanie Snafem");
            sender.sendMessage(ChatColor.YELLOW + "/dq npc gerwant [postaw|usun|tp|rename <nazwa>]" + ChatColor.GRAY + " — zarządzanie Gerwantem z Rudy");
            sender.sendMessage(ChatColor.YELLOW + "/dq gwiazdki <dodaj|usun|ustaw> <gracz> <ilość>" + ChatColor.GRAY + " — zarządzanie saldem");
            sender.sendMessage(ChatColor.YELLOW + "/dq gwiazdki sprawdz <gracz>" + ChatColor.GRAY + " — sprawdza saldo gracza");
            sender.sendMessage(ChatColor.YELLOW + "/dq roll" + ChatColor.GRAY + " — losuje ponownie zadania wszystkim graczom");
            sender.sendMessage(ChatColor.YELLOW + "/dq nether <on|off>" + ChatColor.GRAY + " — włącza lub wyłącza zadania z Netheru");
            sender.sendMessage(ChatColor.YELLOW + "/dq end <on|off>" + ChatColor.GRAY + " — włącza lub wyłącza zadania z Endu");
            sender.sendMessage(ChatColor.YELLOW + "/dq reload" + ChatColor.GRAY + " — przeładowuje konfigurację i pulę zadań");
        }
    }

    @Override public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> suggestions = new ArrayList<>();
        boolean admin = sender.hasPermission("dailyquests.admin");
        if (args.length == 1) {
            suggestions.addAll(List.of("help", "top", "weekly", "gwiazdki", "mapa"));
            if (admin) suggestions.addAll(List.of("npc", "kartograf", "roll", "nether", "end", "reload"));
        } else if (args.length == 2 && args[0].equalsIgnoreCase("mapa")) {
            suggestions.addAll(List.of("pomoc", "potwierdz"));
        } else if (args.length == 2 && args[0].equalsIgnoreCase("kartograf") && admin) {
            suggestions.addAll(List.of("list", "wyczysc"));
        } else if (args.length == 3 && args[0].equalsIgnoreCase("kartograf") && admin
                && args[1].equalsIgnoreCase("wyczysc")) {
            suggestions.add("potwierdz");
        } else if (args.length == 2 && args[0].equalsIgnoreCase("npc") && admin) {
            suggestions.addAll(List.of("quest", "skarbiec", "kartograf", "filip", "snaf", "gerwant"));
        } else if (args.length == 3 && args[0].equalsIgnoreCase("npc") && admin
                && Set.of("quest", "skarbiec", "kartograf", "filip", "snaf", "gerwant").contains(args[1].toLowerCase(Locale.ROOT))) {
            suggestions.addAll(List.of("postaw", "usun", "tp", "rename"));
        } else if (args.length == 2 && args[0].equalsIgnoreCase("gwiazdki") && admin) {
            suggestions.addAll(List.of("dodaj", "usun", "ustaw", "sprawdz"));
        } else if (args.length == 3 && args[0].equalsIgnoreCase("gwiazdki") && admin
                && Set.of("dodaj", "usun", "ustaw", "sprawdz").contains(args[1].toLowerCase(Locale.ROOT))) {
            for (Player online : Bukkit.getOnlinePlayers()) suggestions.add(online.getName());
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("nether") || args[0].equalsIgnoreCase("end")) && admin) {
            suggestions.addAll(List.of("on", "off"));
        }
        String current = args[args.length - 1].toLowerCase(Locale.ROOT);
        suggestions.removeIf(value -> !value.toLowerCase(Locale.ROOT).startsWith(current));
        return suggestions;
    }


    private void requestMapHint(Player player) {
        UUID uuid=player.getUniqueId();
        List<String> mapIds=new ArrayList<>();
        String selectedId=null;
        double nearestDistance=Double.MAX_VALUE;
        try(PreparedStatement query=db.prepareStatement(
                "SELECT map_id,world,x,z FROM dq_treasure_maps WHERE owner_uuid=? AND claimed=0 AND discovered=0")) {
            query.setString(1,uuid.toString());
            try(ResultSet rows=query.executeQuery()) {
                while(rows.next()) {
                    String worldName=rows.getString("world");
                    mapIds.add(worldName);
                    if(!player.getWorld().getName().equals(worldName)) continue;
                    double distance=Math.hypot(player.getLocation().getX()-rows.getInt("x"),
                            player.getLocation().getZ()-rows.getInt("z"));
                    if(distance<nearestDistance) {
                        nearestDistance=distance;
                        selectedId=rows.getString("map_id");
                    }
                }
            }
        } catch(SQLException ex) {
            getLogger().warning("Nie udało się znaleźć najbliższej mapy gracza: "+ex.getMessage());
            player.sendMessage(ChatColor.RED+"Nie udało się odczytać Twoich map skarbów. Spróbuj później.");
            return;
        }
        if(selectedId==null) {
            if(mapIds.isEmpty()) {
                player.sendMessage(ChatColor.RED+"Nie masz żadnej aktywnej mapy skarbów.");
            } else {
                player.sendMessage(ChatColor.YELLOW+"Twoje aktywne skarby znajdują się w innym świecie. Wróć do świata, w którym kupiłeś mapę, aby uzyskać wskazówkę.");
            }
            return;
        }
        long expires=System.currentTimeMillis()+30_000L;
        pendingMapHints.put(uuid,new PendingMapHint(selectedId,expires));
        player.sendMessage(ChatColor.GOLD+"✦ KRZUSŁAW WĘDROWNY — WSKAZÓWKA ✦");
        player.sendMessage(ChatColor.YELLOW+"Mogę wskazać kierunek do najbliższej Twojej skrzyni.");
        player.sendMessage(ChatColor.GRAY+"Koszt: "+ChatColor.GOLD+"5 poziomów doświadczenia");
        player.sendMessage(ChatColor.GRAY+"Aby potwierdzić, wpisz "+ChatColor.YELLOW+"/dq mapa potwierdz");
        player.sendMessage(ChatColor.DARK_GRAY+"Potwierdzenie wygaśnie za 30 sekund.");
    }

    private void confirmMapHint(Player player) {
        UUID uuid=player.getUniqueId();
        PendingMapHint pending=pendingMapHints.remove(uuid);
        if(pending==null || System.currentTimeMillis()>pending.expiresAt()) {
            player.sendMessage(ChatColor.RED+"Nie masz aktywnej prośby o wskazówkę. Użyj /dq mapa pomoc.");
            return;
        }
        if(player.getLevel()<5) {
            player.sendMessage(ChatColor.RED+"Potrzebujesz 5 poziomów doświadczenia, aby kupić wskazówkę.");
            return;
        }
        String worldName=null;
        int x=0,z=0;
        try(PreparedStatement query=db.prepareStatement(
                "SELECT world,x,z FROM dq_treasure_maps WHERE map_id=? AND owner_uuid=? AND claimed=0 AND discovered=0")) {
            query.setString(1,pending.mapId());
            query.setString(2,uuid.toString());
            try(ResultSet row=query.executeQuery()) {
                if(!row.next()) {
                    player.sendMessage(ChatColor.RED+"Ta mapa nie jest już aktywna. Poproś o nową wskazówkę.");
                    return;
                }
                worldName=row.getString("world");
                x=row.getInt("x");
                z=row.getInt("z");
            }
        } catch(SQLException ex) {
            getLogger().warning("Nie udało się odczytać celu wskazówki: "+ex.getMessage());
            player.sendMessage(ChatColor.RED+"Nie udało się pobrać wskazówki. Nie pobrano poziomów.");
            return;
        }
        if(!player.getWorld().getName().equals(worldName)) {
            player.sendMessage(ChatColor.YELLOW+"Musisz znajdować się w świecie, w którym ukryto tę skrzynię. Nie pobrano poziomów.");
            return;
        }
        player.setLevel(player.getLevel()-5);
        double dx=x-player.getLocation().getX();
        double dz=z-player.getLocation().getZ();
        double bearing=(Math.toDegrees(Math.atan2(dx,-dz))+360.0)%360.0;
        String[] directions={"północ","północny wschód","wschód","południowy wschód",
                "południe","południowy zachód","zachód","północny zachód"};
        String direction=directions[(int)Math.floor((bearing+22.5)/45.0)%8];
        int distance=(int)Math.round(Math.hypot(dx,dz));
        player.sendMessage(ChatColor.GOLD+"✦ KRZUSŁAW WĘDROWNY — WSKAZÓWKA ✦");
        player.sendMessage(ChatColor.YELLOW+"Skarb znajduje się na "+ChatColor.GOLD+direction
                +ChatColor.YELLOW+" od Ciebie.");
        player.sendMessage(ChatColor.YELLOW+"Do skrzyni pozostało około "+ChatColor.GOLD+distance
                +ChatColor.YELLOW+" bloków w linii prostej.");
        player.sendMessage(ChatColor.DARK_GRAY+"Wskazówka kosztowała 5 poziomów doświadczenia.");
        player.playSound(player.getLocation(),Sound.BLOCK_NOTE_BLOCK_CHIME,0.8f,1.2f);
    }

    @Override public boolean onCommand(CommandSender sender,Command command,String label,String[] args) {
        // /zadania ma otwierać GUI; aliasy /dq i /dailyquest bez argumentów pokazują pomoc.
        if(command.getName().equalsIgnoreCase("zadania") && args.length==0) {
            if(sender instanceof Player player) open(player);
            else sender.sendMessage(ChatColor.YELLOW + "Tej komendy użyj w grze.");
            return true;
        }
        if(label.equalsIgnoreCase("dailyquest") && args.length==0) { showHelp(sender); return true; }
        if(args.length>0 && args[0].equalsIgnoreCase("mapa")) {
            if(!(sender instanceof Player player)) {
                sender.sendMessage(ChatColor.YELLOW+"Tej komendy użyj w grze.");
                return true;
            }
            if(args.length==2 && args[1].equalsIgnoreCase("pomoc")) {
                requestMapHint(player);
            } else if(args.length==2 && args[1].equalsIgnoreCase("potwierdz")) {
                confirmMapHint(player);
            } else {
                player.sendMessage(ChatColor.YELLOW+"Użycie: /dq mapa pomoc lub /dq mapa potwierdz");
            }
            return true;
        }
        if(args.length>0 && args[0].equalsIgnoreCase("kartograf")) {
            if(!sender.hasPermission("dailyquests.admin")) { sender.sendMessage(ChatColor.RED+"Brak uprawnień."); return true; }
            if(args.length==2 && args[1].equalsIgnoreCase("list")) {
                cartographerNpcSystem.listPurchasedMaps(sender);
            } else if(args.length==3 && args[1].equalsIgnoreCase("tp") && sender instanceof Player player) {
                cartographerNpcSystem.teleportToTreasure(player,args[2]);
            } else if(args.length==2 && args[1].equalsIgnoreCase("wyczysc")) {
                sender.sendMessage(ChatColor.RED+"To usunie wszystkie nieodebrane wpisy map kartografa. Skrzynie w świecie nie zostaną usunięte, ale przestaną być śledzone.");
                sender.sendMessage(ChatColor.YELLOW+"Potwierdź komendą /dq kartograf wyczysc potwierdz");
            } else if(args.length==3 && args[1].equalsIgnoreCase("wyczysc") && args[2].equalsIgnoreCase("potwierdz")) {
                try {
                    int removed=cartographerNpcSystem.clearActiveMaps();
                    sender.sendMessage(ChatColor.GREEN+"Wyczyszczono "+removed+" aktywnych wpisów map kartografa.");
                } catch(SQLException ex) {
                    getLogger().warning("Nie udało się wyczyścić listy map kartografa: "+ex.getMessage());
                    sender.sendMessage(ChatColor.RED+"Nie udało się wyczyścić listy map kartografa.");
                }
            } else {
                sender.sendMessage(ChatColor.YELLOW+"Użycie: /dq kartograf <list|tp <id>|wyczysc [potwierdz]>");
            }
            return true;
        }
        if(args.length>0 && args[0].equalsIgnoreCase("npc")) {
            if(!sender.hasPermission("dailyquests.admin")) { sender.sendMessage(ChatColor.RED+"Brak uprawnień."); return true; }
            if(args.length<2 || !Set.of("quest","skarbiec","kartograf","filip","snaf","gerwant").contains(args[1].toLowerCase(Locale.ROOT))) {
                sender.sendMessage(ChatColor.YELLOW+"Użycie: /dq npc <quest|skarbiec|kartograf|filip|snaf|gerwant> [postaw|usun|tp|rename <nazwa>]"); return true;
            }
            String npcType=args[1].toLowerCase(Locale.ROOT);
            String action=args.length>=3?args[2].toLowerCase(Locale.ROOT):"postaw";
            if(action.equals("rename")) {
                if(args.length<4) { sender.sendMessage(ChatColor.YELLOW+"Użycie: /dq npc "+npcType+" rename <nazwa>"); return true; }
                String npcName=String.join(" ",Arrays.copyOfRange(args,3,args.length));
                if(npcName.isBlank()) { sender.sendMessage(ChatColor.RED+"Nazwa nie może być pusta."); return true; }
                if(npcType.equals("quest")) npcSystem.renameNpc(npcName,sender::sendMessage);
                else if(npcType.equals("skarbiec")) crateNpcSystem.renameNpc(npcName,sender::sendMessage);
                else if(npcType.equals("kartograf")) cartographerNpcSystem.renameNpc(npcName,sender::sendMessage);
                else if(npcType.equals("filip")) filipNpcSystem.renameNpc(npcName,sender::sendMessage);
                else if(npcType.equals("snaf")) snafNpcSystem.renameNpc(npcName,sender::sendMessage);
                else gerwantNpcSystem.renameNpc(npcName,sender::sendMessage);
            } else if(action.equals("postaw")) {
                if(!(sender instanceof Player p)) { sender.sendMessage("Tej komendy użyj w grze."); return true; }
                if(npcType.equals("quest")) npcSystem.spawnAt(p.getLocation(), sender::sendMessage);
                else if(npcType.equals("skarbiec")) { crateNpcSystem.spawnAt(p.getLocation()); sender.sendMessage(ChatColor.GREEN+"Postawiono Strażnika Skarbca."); }
                else if(npcType.equals("kartograf")) cartographerNpcSystem.spawnAt(p.getLocation(), sender::sendMessage);
                else if(npcType.equals("filip")) filipNpcSystem.spawnAt(p.getLocation(), sender::sendMessage);
                else if(npcType.equals("snaf")) snafNpcSystem.spawnAt(p.getLocation(), sender::sendMessage);
                else gerwantNpcSystem.spawnAt(p.getLocation(), sender::sendMessage);
            } else if(action.equals("usun")) {
                if(npcType.equals("quest")) { npcSystem.removeNpc(); sender.sendMessage(ChatColor.GREEN+"Usunięto Michaiła Łomonosowa."); }
                else if(npcType.equals("skarbiec")) { crateNpcSystem.remove(); sender.sendMessage(ChatColor.GREEN+"Usunięto Strażnika Skarbca."); }
                else if(npcType.equals("kartograf")) { cartographerNpcSystem.removeNpc(); sender.sendMessage(ChatColor.GREEN+"Usunięto Krzusława Wędrownego."); }
                else if(npcType.equals("filip")) { filipNpcSystem.removeNpc(); sender.sendMessage(ChatColor.GREEN+"Usunięto Filipa Sznupacza."); }
                else if(npcType.equals("snaf")) { snafNpcSystem.removeNpc(); sender.sendMessage(ChatColor.GREEN+"Usunięto Snafa."); }
                else { gerwantNpcSystem.removeNpc(); sender.sendMessage(ChatColor.GREEN+"Usunięto Gerwanta z Rudy."); }
            } else if(action.equals("tp")) {
                if(!(sender instanceof Player p)) { sender.sendMessage("Tej komendy użyj w grze."); return true; }
                if(npcType.equals("quest")) npcSystem.teleportToNpc(p);
                else if(npcType.equals("skarbiec")) crateNpcSystem.teleport(p);
                else if(npcType.equals("kartograf")) cartographerNpcSystem.teleport(p);
                else if(npcType.equals("filip")) filipNpcSystem.teleport(p);
                else if(npcType.equals("snaf")) snafNpcSystem.teleport(p);
                else gerwantNpcSystem.teleport(p);
            } else sender.sendMessage(ChatColor.YELLOW+"Użycie: /dq npc "+npcType+" [postaw|usun|tp|rename <nazwa>]");
            return true;
        }
        if(args.length>0 && args[0].equalsIgnoreCase("help")) { showHelp(sender); return true; }
        if(args.length>0 && args[0].equalsIgnoreCase("top")){showLeaderboard(sender);return true;}
        if(args.length>0 && args[0].equalsIgnoreCase("weekly")){showWeekly(sender);return true;}
        if(args.length>0 && args[0].equalsIgnoreCase("gwiazdki")) {
            if(args.length==1) {
                if(sender instanceof Player p)crateSystem.showBalance(p);
                else sender.sendMessage(ChatColor.YELLOW+"Użycie: /dq gwiazdki sprawdz <gracz>");
                return true;
            }
            if(!sender.hasPermission("dailyquests.admin")) {
                sender.sendMessage(ChatColor.RED+"Brak uprawnień.");
                return true;
            }
            String action=args[1].toLowerCase(Locale.ROOT);
            if(!Set.of("dodaj","usun","ustaw","sprawdz").contains(action) ||
                    args.length != (action.equals("sprawdz") ? 3 : 4)) {
                sender.sendMessage(ChatColor.YELLOW+"Użycie: /dq gwiazdki <dodaj|usun|ustaw|sprawdz> <gracz> [ilość]");
                return true;
            }
            @SuppressWarnings("deprecation")
            OfflinePlayer target=Bukkit.getOfflinePlayer(args[2]);
            if(!target.hasPlayedBefore() && !target.isOnline()) {
                sender.sendMessage(ChatColor.RED+"Ten gracz nie był jeszcze na serwerze: "+args[2]);
                return true;
            }
            if(action.equals("sprawdz")) {
                sender.sendMessage(ChatColor.GOLD+"★ "+target.getName()+": "+crateSystem.getStars(target.getUniqueId())+" gwiazdek.");
                return true;
            }
            int amount;
            try {
                amount=Integer.parseInt(args[3]);
                if(amount<0) throw new NumberFormatException();
            } catch(NumberFormatException ex) {
                sender.sendMessage(ChatColor.RED+"Podaj nieujemną liczbę całkowitą.");
                return true;
            }
            if(crateSystem.modifyStars(target.getUniqueId(),action,amount)) {
                int balance=crateSystem.getStars(target.getUniqueId());
                sender.sendMessage(ChatColor.GREEN+"Zmieniono gwiazdki gracza "+target.getName()+". Aktualne saldo: "+balance+" ★");
                if(target.isOnline() && target.getPlayer()!=null)
                    target.getPlayer().sendMessage(ChatColor.GOLD+"★ Administrator zmienił Twoje gwiazdki. Saldo: "+balance+" ★");
            } else sender.sendMessage(ChatColor.RED+"Nie udało się zmienić gwiazdek (sprawdź konsolę).");
            return true;
        }
        if(args.length>0 && args[0].equalsIgnoreCase("roll")) {
            if(!sender.hasPermission("dailyquests.admin")){sender.sendMessage(ChatColor.RED+"Brak uprawnien.");return true;}
            rerollAll(sender);
            return true;
        }
        if(args.length>0 && (args[0].equalsIgnoreCase("nether") || args[0].equalsIgnoreCase("end"))) {
            if(!sender.hasPermission("dailyquests.admin")){sender.sendMessage(ChatColor.RED+"Brak uprawnien.");return true;}
            String dimension=args[0].equalsIgnoreCase("nether") ? "NETHER" : "THE_END";
            String configPath="dimensions."+(dimension.equals("NETHER")?"nether":"end")+"-enabled";
            if(args.length!=2 || (!args[1].equalsIgnoreCase("on") && !args[1].equalsIgnoreCase("off"))) {
                sender.sendMessage(ChatColor.YELLOW+"Użycie: /dq "+(dimension.equals("NETHER")?"nether":"end")+" <on|off>");
                return true;
            }
            boolean enabled=args[1].equalsIgnoreCase("on");
            getConfig().set(configPath,enabled);
            saveConfig();
            if(!enabled) replaceDisabledDimensionTasks(dimension);
            cache.clear();
            for(Player online:Bukkit.getOnlinePlayers()) {
                ensureTasks(online);
                if(TITLE.equals(online.getOpenInventory().getTitle())) open(online);
            }
            String dimensionMessage;
            if(dimension.equals("NETHER")) {
                dimensionMessage=enabled
                        ? " włączone. Dodano 3 dodatkowe zadania; dzienny zestaw ma teraz "
                                + requiredTaskCount() + " zadań."
                        : " wyłączone. Zadania Netheru usunięto z aktywnego zestawu; pozostałe postępy zachowano.";
            } else {
                dimensionMessage=enabled
                        ? " włączone. Dodano 3 dodatkowe zadania Endu; dzienny zestaw ma teraz "
                                + requiredTaskCount() + " zadań."
                        : " wyłączone. Zadania Endu usunięto z aktywnego zestawu; pozostałe postępy zachowano.";
            }
            sender.sendMessage(ChatColor.GREEN+"DailyQuests: zadania "+(dimension.equals("NETHER")?"Netheru":"Endu")+dimensionMessage);
            return true;
        }
        if(args.length>0 && args[0].equalsIgnoreCase("reload")){
            if(!sender.hasPermission("dailyquests.admin")){sender.sendMessage(ChatColor.RED+"Brak uprawnien.");return true;}
            reloadConfig();reloadTaskPool();cache.clear();sender.sendMessage(ChatColor.GREEN+"DailyQuests: przeladowano konfigurację i pulę zadań.");return true;
        }
        if(args.length==0 || args[0].equalsIgnoreCase("help")) { showHelp(sender); return true; }
        sender.sendMessage(ChatColor.RED + "Nieznana komenda: /" + label + " " + String.join(" ", args));
        sender.sendMessage(ChatColor.GRAY + "Wpisz " + ChatColor.YELLOW + "/dq help" + ChatColor.GRAY + ", aby zobaczyć dostępne komendy.");
        showHelp(sender);
        return true;
    }
    private void replaceDisabledDimensionTasks(String dimension) {
        // Nether and End are separate additional sets. ensureTasks() rebuilds
        // the active slot list while preserving progress in the other dimensions.
        if (dimension.equals("NETHER") || dimension.equals("THE_END")) return;
        String day=today();
        ConfigurationSection section=pool();
        if(section==null) return;
        List<String> candidateIds=new ArrayList<>();
        for(String id:section.getKeys(false)) {
            Task candidate=loadTask(id);
            if(candidate!=null && !candidate.dimension.equals(dimension)
                    && !candidate.dimension.equals("NETHER") && isTaskEnabled(candidate))
                candidateIds.add(id);
        }
        try(PreparedStatement players=db.prepareStatement("SELECT DISTINCT uuid FROM player_tasks WHERE day=?")) {
            players.setString(1,day);
            try(ResultSet playerRows=players.executeQuery()) {
                while(playerRows.next()) {
                    String uuid=playerRows.getString(1);
                    List<TaskSlot> replacements=new ArrayList<>();
                    Set<String> assigned=tasksAssignedRecently(UUID.fromString(uuid));
                    if (assigned == null) continue;
                    try(PreparedStatement rows=db.prepareStatement("SELECT slot,task_id FROM player_tasks WHERE uuid=? AND day=? ORDER BY slot")) {
                        rows.setString(1,uuid); rows.setString(2,day);
                        try(ResultSet tasks=rows.executeQuery()) {
                            while(tasks.next()) {
                                int slot=tasks.getInt(1);
                                String taskId=tasks.getString(2);
                                assigned.add(taskId);
                                Task current=loadTask(taskId);
                                if(current!=null && current.dimension.equals(dimension))
                                    replacements.add(new TaskSlot(slot,taskId));
                            }
                        }
                    }
                    List<String> available=new ArrayList<>(candidateIds);
                    available.removeIf(assigned::contains);
                    Collections.shuffle(available);
                    int count=Math.min(replacements.size(),available.size());
                    for(int i=0;i<count;i++) {
                        TaskSlot slot=replacements.get(i);
                        String nextId=available.get(i);
                        try(PreparedStatement update=db.prepareStatement("UPDATE player_tasks SET task_id=?,progress=0,claimed=0 WHERE uuid=? AND day=? AND slot=?")) {
                            update.setString(1,nextId); update.setString(2,uuid); update.setString(3,day); update.setInt(4,slot.slot());
                            update.executeUpdate();
                        }
                        try(PreparedStatement history=db.prepareStatement("INSERT OR REPLACE INTO task_history(uuid,task_id,assigned_day) VALUES(?,?,?)")) {
                            history.setString(1,uuid); history.setString(2,nextId); history.setString(3,day);
                            history.executeUpdate();
                        }
                        assigned.add(nextId);
                    }
                    if(count<replacements.size())
                        getLogger().warning("Nie znaleziono wystarczającej liczby zamienników dla "+uuid+" ("+dimension+").");
                }
            }
        } catch(SQLException ex) {
            getLogger().severe("Nie udało się wymienić zadań "+dimension+": "+ex.getMessage());
        }
    }

    boolean isDimensionEnabled(String dimension) {
        String normalized = dimension == null ? "OVERWORLD" : dimension.toUpperCase(Locale.ROOT);
        if (normalized.equals("NETHER")) return getConfig().getBoolean("dimensions.nether-enabled", false);
        if (normalized.equals("END") || normalized.equals("THE_END")) return getConfig().getBoolean("dimensions.end-enabled", false);
        return true;
    }

    private boolean isTaskEnabled(Task task) {
        return task != null && isDimensionEnabled(task.dimension)
                && (!task.requiresNether || isDimensionEnabled("NETHER"));
    }
    private boolean dimensionMatches(Task t, World world) {
        if (!isTaskEnabled(t)) return false;

        // Nether quests are challenges by objective, not by location.
        // Once Nether quests are enabled, players can complete their block,
        // kill, fishing, and other tracked objectives in any dimension.
        if (t.dimension.equals("NETHER")) return true;

        String actual=world.getEnvironment().name();
        String required=t.dimension.equals("END") ? "THE_END" : t.dimension;
        return required.equals("OVERWORLD") ? actual.equals("NORMAL") : required.equals(actual);
    }
    private String weekKey(){java.time.temporal.WeekFields wf=java.time.temporal.WeekFields.ISO;LocalDate d=LocalDate.now(zone);return d.get(wf.weekBasedYear())+"-W"+String.format(Locale.ROOT,"%02d",d.get(wf.weekOfWeekBasedYear()));}
    private boolean claimDailySetBonus(Player player,String dimension) {
        try(PreparedStatement statement=db.prepareStatement(
                "INSERT OR IGNORE INTO daily_set_rewards(uuid,day,dimension) VALUES(?,?,?)")) {
            statement.setString(1,player.getUniqueId().toString());
            statement.setString(2,today());
            statement.setString(3,dimension);
            return statement.executeUpdate()==1;
        } catch(SQLException ex) {
            getLogger().warning("Nie udało się zapisać bonusu za komplet "+dimension+": "+ex.getMessage());
            return false;
        }
    }

    private void incrementCompleted(UUID uuid){try(PreparedStatement p=db.prepareStatement("INSERT INTO player_stats(uuid,total_completed) VALUES(?,1) ON CONFLICT(uuid) DO UPDATE SET total_completed=total_completed+1")){p.setString(1,uuid.toString());p.executeUpdate();}catch(SQLException e){getLogger().warning(e.getMessage());}}
    private void updateStreak(Player p) {
        String day = today();
        try (PreparedStatement q = db.prepareStatement("SELECT streak,last_streak_day FROM player_stats WHERE uuid=?")) {
            q.setString(1, p.getUniqueId().toString());
            try (ResultSet r = q.executeQuery()) {
                int streak = 0;
                String last = "";
                if (r.next()) { streak = r.getInt(1); last = r.getString(2); }
                if (day.equals(last)) return;
                String yesterday = LocalDate.now(zone).minusDays(1).toString();
                streak = last.equals(yesterday) ? streak + 1 : 1;
                try (PreparedStatement u = db.prepareStatement("INSERT INTO player_stats(uuid,streak,last_streak_day) VALUES(?,?,?) ON CONFLICT(uuid) DO UPDATE SET streak=excluded.streak,last_streak_day=excluded.last_streak_day")) {
                    u.setString(1, p.getUniqueId().toString());
                    u.setInt(2, streak);
                    u.setString(3, day);
                    u.executeUpdate();
                }
                p.sendMessage(ChatColor.GOLD + "Seria ukończonych dni: " + ChatColor.YELLOW + streak + " ★");
                Bukkit.broadcastMessage(ChatColor.GOLD + "✦ " + ChatColor.WHITE + p.getName()
                        + ChatColor.GRAY + " ukończył wszystkie " + requiredTaskCount() + " zadań dziennych! "
                        + ChatColor.GOLD + "Seria: " + ChatColor.YELLOW + "dzień " + streak + " ★");
                if (streak % 7 == 0) {
                    p.giveExp(500);
                    p.sendMessage(ChatColor.LIGHT_PURPLE + "7-dniowa seria! Bonus: 500 XP.");
                }
            }
        } catch (SQLException e) { getLogger().warning(e.getMessage()); }
    }
    private record WeeklyChallenge(String type,String target,int amount,String title,String description,int xp,int emeralds,String dimension) {
        WeeklyChallenge(String type,String target,int amount,String title,String description,int xp,int emeralds) {
            this(type,target,amount,title,description,xp,emeralds,"OVERWORLD");
        }
    }
    private static final WeeklyChallenge[] WEEKLY_POOL = {
        new WeeklyChallenge("WALK","ANY",12000,"Wielka wyprawa","Przemierz 12 000 bloków pieszo",2500,12),
        new WeeklyChallenge("SWIM","ANY",2500,"Władca oceanów","Przepłyń 2 500 bloków",2200,10),
        new WeeklyChallenge("BREAK","DIAMOND_ORE",96,"Gorączka diamentów","Wykop 96 rud diamentu",2600,12),
        new WeeklyChallenge("KILL","ZOMBIE",180,"Pogromca nieumarłych","Pokonaj 180 zombie",2300,10),
        new WeeklyChallenge("KILL","SKELETON",150,"Łowca kości","Pokonaj 150 szkieletów",2300,10),
        new WeeklyChallenge("CRAFT","ANY",640,"Mistrz rzemiosła","Wytwórz 640 przedmiotów",2200,10),
        new WeeklyChallenge("FISH","ANY",80,"Głębinowy połów","Złów 80 ryb lub skarbów",2200,10),
        new WeeklyChallenge("ENCHANT","ANY",18,"Zaklinacz","Zaklnij 18 przedmiotów",2500,12),
        new WeeklyChallenge("BREED","ANY",45,"Hodowca","Rozmnoż 45 zwierząt",2100,10),
        new WeeklyChallenge("TRADE","ANY",100,"Kupiec tygodnia","Dokonaj 100 wymian z osadnikami",2300,10),
        new WeeklyChallenge("ANVIL","ANY",35,"Kowal","Połącz lub napraw 35 przedmiotów w kowadle",2400,11),
        new WeeklyChallenge("BREAK","ANCIENT_DEBRIS",24,"Relikt Netheru","Wykop 24 pradawne zgliszcza",3000,15,"NETHER")
    };
    private WeeklyChallenge weeklyChallenge() {
        long week=LocalDate.now(zone).with(java.time.DayOfWeek.MONDAY).toEpochDay()/7L;
        int start=Math.floorMod(week,WEEKLY_POOL.length);
        for(int offset=0;offset<WEEKLY_POOL.length;offset++) {
            WeeklyChallenge candidate=WEEKLY_POOL[(start+offset)%WEEKLY_POOL.length];
            if(isDimensionEnabled(candidate.dimension())) return candidate;
        }
        return WEEKLY_POOL[0];
    }
    private String weeklyChallengeId(WeeklyChallenge challenge) {
        return challenge.type()+":"+challenge.target()+":"+challenge.title();
    }
    private int[] weeklyProgress(UUID uuid,WeeklyChallenge challenge) throws SQLException {
        try(PreparedStatement query=db.prepareStatement("SELECT progress,claimed,challenge_id FROM weekly_tasks WHERE uuid=? AND week=?")) {
            query.setString(1,uuid.toString()); query.setString(2,weekKey());
            try(ResultSet result=query.executeQuery()) {
                if(result.next() && weeklyChallengeId(challenge).equals(result.getString(3)))
                    return new int[]{result.getInt(1),result.getInt(2)};
            }
        }
        return new int[]{0,0};
    }
    private void updateWeekly(Player p,String type,String target,int amount) {
        if(amount<=0) return;
        WeeklyChallenge c=weeklyChallenge();
        if(!isDimensionEnabled(c.dimension()) || !c.type().equals(type)||(!c.target().equals("ANY")&&!c.target().equals(target))) return;
        String week = weekKey();
        int previous = 0;
        try {
            int[] before = weeklyProgress(p.getUniqueId(), c);
            previous = before[0];
        } catch (SQLException ex) {
            getLogger().warning("Błąd odczytu postępu weekly: " + ex.getMessage());
        }
        try(PreparedStatement q=db.prepareStatement(
                "INSERT INTO weekly_tasks(uuid,week,progress,claimed,challenge_id) VALUES(?,?,?,0,?) " +
                "ON CONFLICT(uuid,week) DO UPDATE SET " +
                "progress=CASE WHEN weekly_tasks.challenge_id=excluded.challenge_id THEN MIN("+c.amount()+",weekly_tasks.progress+excluded.progress) ELSE MIN("+c.amount()+",excluded.progress) END, " +
                "claimed=CASE WHEN weekly_tasks.challenge_id=excluded.challenge_id THEN weekly_tasks.claimed ELSE 0 END, " +
                "challenge_id=excluded.challenge_id " +
                "WHERE weekly_tasks.claimed=0 OR weekly_tasks.challenge_id<>excluded.challenge_id")) {
            q.setString(1,p.getUniqueId().toString());q.setString(2,week);q.setInt(3,amount);q.setString(4,weeklyChallengeId(c));q.executeUpdate();
            int[] after = weeklyProgress(p.getUniqueId(), c);
            if (previous < c.amount() && after[0] >= c.amount() && after[1] == 0) {
                Bukkit.broadcastMessage(ChatColor.GOLD + "✦ " + ChatColor.YELLOW + p.getName()
                        + ChatColor.GOLD + " ukończył wyzwanie weekendowe: " + ChatColor.YELLOW + c.title());
            }
        } catch(SQLException e) { getLogger().warning("Błąd postępu weekly: "+e.getMessage()); }
    }
    void openWeeklyPreview(Player player) {
        WeeklyChallenge challenge = weeklyChallenge();
        String week = weekKey();
        int progress = 0;
        boolean claimed = false;
        try {
            int[] state=weeklyProgress(player.getUniqueId(),challenge);
            progress=state[0]; claimed=state[1]==1;
        } catch (SQLException ex) {
            player.sendMessage(ChatColor.RED + "Nie udało się odczytać wyzwania tygodnia.");
            return;
        }

        String title = ChatColor.DARK_GRAY + "✦ WYZWANIE TYGODNIA ✦";
        Inventory inventory = Bukkit.createInventory(null, 27, title);
        ItemStack filler = make(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int slot = 0; slot < 27; slot++) inventory.setItem(slot, filler);
        inventory.setItem(4, make(Material.CLOCK, ChatColor.GOLD + "✦ WYZWANIE TYGODNIA ✦",
                List.of(ChatColor.GRAY + "Aktualne wyzwanie: " + ChatColor.WHITE + week,
                        ChatColor.DARK_GRAY + "Dostępne bezpośrednio w /zadania")));
        int current = Math.min(progress, challenge.amount());
        inventory.setItem(11, make(Material.WRITABLE_BOOK, ChatColor.YELLOW + challenge.title(),
                List.of(ChatColor.GRAY + challenge.description(), "",
                        ChatColor.DARK_GRAY + "POSTĘP",
                        progressBar(current, challenge.amount()),
                        ChatColor.AQUA.toString() + current + ChatColor.GRAY + " / " + challenge.amount(),
                        claimed ? ChatColor.GREEN + "Nagroda odebrana"
                                : current >= challenge.amount() ? ChatColor.GOLD + "Wyzwanie ukończone"
                                : ChatColor.YELLOW + "W trakcie realizacji")));
        inventory.setItem(15, make(claimed ? Material.LIME_SHULKER_BOX : Material.CHEST, ChatColor.GOLD + "NAGRODA",
                List.of(ChatColor.GREEN + "+" + challenge.xp() + " XP",
                        ChatColor.GREEN + "+" + challenge.emeralds() + " szmaragdów",
                        ChatColor.YELLOW + "+10 ★",
                        "",
                        claimed ? ChatColor.GREEN + "Nagroda odebrana"
                                : current >= challenge.amount() ? ChatColor.YELLOW + "Kliknij, aby odebrać nagrodę"
                                : ChatColor.DARK_GRAY + "Ukończ wyzwanie, aby odebrać nagrodę.")));
        inventory.setItem(22, make(Material.BARRIER, ChatColor.RED + "ZAMKNIJ PODGLĄD",
                List.of(ChatColor.GRAY + "Powrót do gry.")));
        player.openInventory(inventory);
    }

    @EventHandler
    public void onWeeklyPreviewClick(InventoryClickEvent event) {
        if (!(ChatColor.DARK_GRAY + "✦ WYZWANIE TYGODNIA ✦").equals(event.getView().getTitle())) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (event.getRawSlot() == 22) {
            player.closeInventory();
            return;
        }
        if (event.getRawSlot() == 15) {
            claimWeeklyReward(player);
            if (player.isOnline()) openWeeklyPreview(player);
        }
    }

    private void claimWeeklyReward(Player player) {
        WeeklyChallenge challenge = weeklyChallenge();
        String week = weekKey();
        int[] state;
        try {
            state = weeklyProgress(player.getUniqueId(), challenge);
        } catch (SQLException ex) {
            player.sendMessage(ChatColor.RED + "Nie udało się odczytać wyzwania tygodnia.");
            getLogger().warning("Błąd odczytu nagrody tygodniowej: " + ex.getMessage());
            return;
        }

        int progress = Math.min(state[0], challenge.amount());
        if (state[1] == 1) {
            player.sendMessage(ChatColor.GREEN + "Nagroda za wyzwanie tygodnia została już odebrana.");
            return;
        }
        if (progress < challenge.amount()) {
            player.sendMessage(ChatColor.RED + "Najpierw ukończ wyzwanie tygodnia: "
                    + progress + "/" + challenge.amount() + ".");
            return;
        }

        try (PreparedStatement claim = db.prepareStatement(
                "UPDATE weekly_tasks SET claimed=1 WHERE uuid=? AND week=? AND challenge_id=? AND progress>=? AND claimed=0")) {
            claim.setString(1, player.getUniqueId().toString());
            claim.setString(2, week);
            claim.setString(3, weeklyChallengeId(challenge));
            claim.setInt(4, challenge.amount());
            if (claim.executeUpdate() != 1) {
                player.sendMessage(ChatColor.RED + "Nie udało się odebrać nagrody. Otwórz wyzwanie ponownie.");
                return;
            }
        } catch (SQLException ex) {
            player.sendMessage(ChatColor.RED + "Wystąpił błąd podczas odbierania nagrody.");
            getLogger().warning("Błąd zapisu odbioru nagrody tygodniowej: " + ex.getMessage());
            return;
        }

        player.giveExp(challenge.xp());
        Map<Integer, ItemStack> overflow = player.getInventory().addItem(
                new ItemStack(Material.EMERALD, challenge.emeralds()));
        overflow.values().forEach(item -> player.getWorld().dropItemNaturally(player.getLocation(), item));
        crateSystem.awardStars(player, 10);
        player.sendMessage(ChatColor.GREEN + "Odebrano nagrodę za wyzwanie tygodnia: "
                + challenge.xp() + " XP, " + challenge.emeralds() + " szmaragdów i 10 ★.");
    }

    private void showWeekly(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Tylko gracz może sprawdzić wyzwanie.");
            return;
        }
        WeeklyChallenge challenge = weeklyChallenge();
        int progress;
        boolean claimed;
        try {
            int[] state = weeklyProgress(player.getUniqueId(), challenge);
            progress = state[0];
            claimed = state[1] == 1;
        } catch (SQLException ex) {
            player.sendMessage(ChatColor.RED + "Błąd odczytu wyzwania.");
            return;
        }

        player.sendMessage(ChatColor.GOLD + "━━━━━━━━ WYZWANIE TYGODNIA ━━━━━━━━");
        player.sendMessage(ChatColor.YELLOW + challenge.title());
        player.sendMessage(ChatColor.GRAY + challenge.description() + ".");
        player.sendMessage(ChatColor.GRAY + "Postęp: " + ChatColor.AQUA
                + Math.min(progress, challenge.amount()) + "/" + challenge.amount());
        if (progress >= challenge.amount() && !claimed) {
            claimWeeklyReward(player);
        } else if (claimed) {
            player.sendMessage(ChatColor.GREEN + "Nagroda odebrana.");
        } else {
            player.sendMessage(ChatColor.GRAY + "Nagroda: " + ChatColor.GREEN
                    + challenge.xp() + " XP, " + challenge.emeralds() + " szmaragdów i 10 ★");
        }
    }

    private void showLeaderboard(CommandSender sender){sender.sendMessage(ChatColor.GOLD+"━━ RANKING DAILY QUESTS ━━");try(Statement s=db.createStatement();ResultSet r=s.executeQuery("SELECT uuid,total_completed,streak FROM player_stats ORDER BY total_completed DESC LIMIT 10")){int i=1;while(r.next()){OfflinePlayer op=Bukkit.getOfflinePlayer(UUID.fromString(r.getString(1)));sender.sendMessage(ChatColor.YELLOW+"#"+i+" "+ChatColor.WHITE+(op.getName()==null?"Gracz":op.getName())+ChatColor.GRAY+" — "+ChatColor.GREEN+r.getInt(2)+" zadań "+ChatColor.DARK_GRAY+"(seria: "+r.getInt(3)+")");i++;}if(i==1)sender.sendMessage(ChatColor.GRAY+"Brak wyników.");}catch(SQLException e){sender.sendMessage(ChatColor.RED+"Błąd rankingu.");}}

    private void open(Player p) {
        List<Task> tasks=ensureTasks(p);
        Inventory inv=Bukkit.createInventory(null,54,TITLE);
        ItemStack dark=make(Material.BLUE_STAINED_GLASS_PANE," ",List.of());
        ItemStack accent=make(Material.LIGHT_BLUE_STAINED_GLASS_PANE," ",List.of());
        for(int i=0;i<54;i++) inv.setItem(i,dark);
        // Ramka boczna - rzędy zadań i separatory pozostają czytelne.
        for(int row : new int[]{0,2,4,5}){inv.setItem(row*9,accent);inv.setItem(row*9+8,accent);}
        inv.setItem(0,make(Material.GOLD_BLOCK,ChatColor.GOLD+"✦",List.of(ChatColor.YELLOW+"Dziennik przygód")));
        inv.setItem(8,make(Material.GOLD_BLOCK,ChatColor.GOLD+"✦",List.of(ChatColor.YELLOW+"Dziennik przygód")));
        // Górny pasek: sześć elementów w dwóch równych grupach, z wolnym środkiem.
        inv.setItem(1,make(Material.CLOCK,ChatColor.GOLD+"✦ WYZWANIE TYGODNIA ✦",
                List.of(ChatColor.GRAY+"Kliknij, aby zobaczyć postęp i nagrodę.")));
        inv.setItem(2,make(Material.BOOK,ChatColor.YELLOW+"✦ POSTĘP DNIA",
                List.of(ChatColor.GRAY+"Sprawdź ukończone i odebrane zadania.")));
        inv.setItem(3,make(rerollMode.contains(p.getUniqueId())?Material.REDSTONE_BLOCK:Material.EXPERIENCE_BOTTLE,
                rerollMode.contains(p.getUniqueId())?ChatColor.RED+"ANULUJ PRZERZUT":ChatColor.GOLD+"⚒ PRZERZUĆ ZADANIE",
                List.of(ChatColor.GRAY+"Koszt: "+ChatColor.YELLOW+"5 poziomów XP",
                        ChatColor.GRAY+"Kliknij, a następnie wybierz zadanie.")));
        inv.setItem(5,make(Material.WRITABLE_BOOK,ChatColor.GREEN+"✦ OVERWORLD ✦",
                List.of(ChatColor.GRAY+"5 codziennych wyzwań.",ChatColor.GREEN+"● AKTYWNY")));
        inv.setItem(6,make(isDimensionEnabled("NETHER")?Material.NETHERRACK:Material.GRAY_DYE,
                (isDimensionEnabled("NETHER")?ChatColor.RED:ChatColor.DARK_GRAY)+"✦ NETHER ✦",
                isDimensionEnabled("NETHER")
                        ?List.of(ChatColor.GRAY+"3 dodatkowe wyzwania.",ChatColor.GOLD+"2 ★ za zadanie")
                        :List.of(ChatColor.GRAY+"Wymiar wyłączony.")));
        inv.setItem(7,make(isDimensionEnabled("THE_END")?Material.END_STONE:Material.GRAY_DYE,
                (isDimensionEnabled("THE_END")?ChatColor.LIGHT_PURPLE:ChatColor.DARK_GRAY)+"✦ END ✦",
                isDimensionEnabled("THE_END")
                        ?List.of(ChatColor.GRAY+"3 dodatkowe wyzwania.",ChatColor.GOLD+"3 ★ za zadanie")
                        :List.of(ChatColor.GRAY+"Wymiar wyłączony.")));
        // Pełny separator oddziela górne menu od zadań Overworldu.
        // Drugi separator oddziela Overworld od wspólnego rzędu Nether + End.
        ItemStack separator=make(Material.CYAN_STAINED_GLASS_PANE,ChatColor.DARK_AQUA+" ",List.of());
        for(int slot=9;slot<18;slot++) inv.setItem(slot,separator);
        for(int slot=27;slot<36;slot++) inv.setItem(slot,separator);
        // Centralny slot rozdziela trzy zadania Netheru od trzech zadań Endu.
        inv.setItem(40,make(Material.MAGENTA_STAINED_GLASS_PANE,ChatColor.DARK_PURPLE+"✦",List.of(ChatColor.LIGHT_PURPLE+"Granica wymiarów")));
        WeeklyChallenge weekly = weeklyChallenge();
        int weeklyProgress = 0;
        boolean weeklyClaimed = false;
        try {
            int[] state=weeklyProgress(p.getUniqueId(),weekly);
            weeklyProgress=state[0]; weeklyClaimed=state[1]==1;
        } catch (SQLException ex) {
            getLogger().warning("Nie udało się odczytać podsumowania wyzwania tygodnia: " + ex.getMessage());
        }
        int weeklyCurrent = Math.min(weeklyProgress, weekly.amount());
        // Szczegóły wyzwania tygodnia i statystyki są dostępne po kliknięciu skrótów w górnym pasku.
        inv.setItem(1,make(Material.CLOCK,ChatColor.LIGHT_PURPLE+"✦ WYZWANIE TYGODNIA ✦",
                List.of(ChatColor.YELLOW+weekly.title(),ChatColor.GRAY+weekly.description(),"",
                        ChatColor.DARK_AQUA+"▸ POSTĘP",progressBar(weeklyCurrent,weekly.amount()),
                        ChatColor.AQUA.toString()+weeklyCurrent+ChatColor.GRAY+" / "+weekly.amount(),
                        weeklyClaimed?ChatColor.GREEN+"✔ Nagroda odebrana"
                                :weeklyCurrent>=weekly.amount()?ChatColor.GOLD+"★ Ukończone":ChatColor.YELLOW+"◷ W trakcie",
                        "",ChatColor.GREEN+"Nagroda: "+weekly.xp()+" XP, "+weekly.emeralds()+" szmaragdów, 10 ★",
                        ChatColor.YELLOW+"Kliknij, aby zobaczyć szczegóły.")));
        inv.setItem(2,make(Material.CLOCK,ChatColor.AQUA+"POSTĘP DNIA",
                List.of(ChatColor.GRAY+"Ukończone: "+ChatColor.GREEN+tasks.stream().filter(t->t.progress>=t.amount).count()+ChatColor.GRAY+"/"+requiredTaskCount(),
                        ChatColor.GRAY+"Odebrane: "+ChatColor.YELLOW+tasks.stream().filter(t->t.claimed).count()+ChatColor.GRAY+"/"+requiredTaskCount(),
                        ChatColor.DARK_GRAY+"Bonus Overworld: "+ChatColor.GOLD+"250 XP + 5 ★",
                        ChatColor.DARK_GRAY+"Bonus Nether / End: "+ChatColor.GOLD+"5 ★")));
        // Zakładki wymiarów znajdują się w górnym pasku GUI.
        // Każdy wymiar ma własny rząd. Pozycje są wyliczane według wymiaru,
        // a nie indeksu na wspólnej liście - działa też przy wyłączonym Netherze lub Endzie.
        for(int i=0;i<tasks.size();i++){
            Task t=tasks.get(i);
            int slot=taskSlot(tasks,i);
            if(slot<0) continue;
            Material icon=taskIcon(t);
            String status=t.claimed?ChatColor.GREEN+"✔ NAGRODA ODEBRANA":t.progress>=t.amount?ChatColor.GOLD+"★ UKOŃCZONE - ODBIERZ!":ChatColor.AQUA+"◷ W TRAKCIE";
            List<String> lore=new ArrayList<>();
            lore.add(ChatColor.GRAY+t.description);
            ChatColor tier=t.difficulty.equals("HARD")?ChatColor.RED:t.difficulty.equals("EASY")?ChatColor.GREEN:ChatColor.YELLOW;
            lore.add(tier+"Trudność: "+(t.difficulty.equals("HARD")?"TRUDNE":t.difficulty.equals("EASY")?"ŁATWE":"ŚREDNIE"));
            lore.add("");
            lore.add(ChatColor.DARK_GRAY+"POSTĘP");
            lore.add(progressBar(t.progress,t.amount));
            lore.add(ChatColor.WHITE.toString()+t.progress+ChatColor.GRAY+" / "+ChatColor.WHITE+t.amount);
            lore.add("");
            lore.add(ChatColor.DARK_AQUA+"▸ CEL");
            if(t.type.equals("COMBO")) {
                lore.add(ChatColor.LIGHT_PURPLE+"✦ ZADANIE COMBO");
                for(ComboPart part:t.comboParts) lore.add((part.progress>=part.amount?ChatColor.GREEN:ChatColor.YELLOW)+"• "+ChatColor.WHITE+ChatColor.stripColor(part.label)+ChatColor.GRAY+" ("+part.progress+"/"+part.amount+")");
            } else if(!t.target.equals("ANY")) lore.add(ChatColor.AQUA+"✦ "+targetActionLabel(t.type)+": "+t.target);
            lore.add("");
            lore.add(ChatColor.DARK_AQUA+"▸ NAGRODA");
            lore.add(ChatColor.GREEN+"✦ "+t.xp+" XP");
            Material rewardMaterial=material(t.rewardItem);
            String rewardLabel=rewardMaterial==Material.POTION&&!t.rewardPotionName.isBlank()
                    ?t.rewardPotionName:t.rewardItem;
            if(!t.rewardItem.isBlank()) lore.add(ChatColor.AQUA+"✦ "+t.itemAmount+"x "+rewardLabel);
            lore.add("");
            lore.add(status);
            ChatColor nameColor=t.claimed?ChatColor.GREEN:t.progress>=t.amount?ChatColor.GOLD:ChatColor.WHITE;
            Material displayIcon=t.claimed?Material.PLAYER_HEAD:icon;
            if(t.claimed) lore.add(ChatColor.GREEN+"✔ Zadanie zaliczone i nagroda odebrana");
            ItemStack taskItem=t.claimed
                    ? claimedTaskHead(nameColor+t.name,lore)
                    : make(displayIcon,nameColor+t.name,lore);
            if((rewardMaterial!=null && !t.rewardItem.isBlank()) || !t.target.equals("ANY")) {
                List<Component> translatedLore=new ArrayList<>();
                String rewardPrefix=ChatColor.AQUA+"✦ "+t.itemAmount+"x "+rewardLabel;
                String targetPrefix=ChatColor.AQUA+"✦ "+targetActionLabel(t.type)+": "+t.target;
                for(String line:lore) {
                    if(rewardMaterial==Material.POTION && line.equals(rewardPrefix)) {
                        translatedLore.add(LegacyComponentSerializer.legacySection().deserialize(line));
                    } else if(rewardMaterial!=null && line.equals(rewardPrefix)) {
                        translatedLore.add(Component.text("✦ "+t.itemAmount+"x ",NamedTextColor.AQUA)
                                .append(Component.translatable(rewardMaterial.getTranslationKey())));
                    } else if(line.equals(targetPrefix)) {
                        Component prefix=Component.text("✦ "+targetActionLabel(t.type)+": ",NamedTextColor.AQUA);
                        Material targetMaterial=material(t.target);
                        if(targetMaterial!=null) translatedLore.add(prefix
                                .append(Component.translatable(targetMaterial.getTranslationKey())));
                        else {
                            EntityType targetEntity;
                            try { targetEntity=EntityType.valueOf(t.target); }
                            catch(Exception ignored) { targetEntity=null; }
                            if(targetEntity!=null) translatedLore.add(prefix
                                    .append(Component.translatable(targetEntity.getTranslationKey())));
                            else translatedLore.add(LegacyComponentSerializer.legacySection().deserialize(line));
                        }
                    } else translatedLore.add(LegacyComponentSerializer.legacySection().deserialize(line));
                }
                ItemMeta taskMeta=taskItem.getItemMeta();
                taskMeta.lore(translatedLore);
                taskItem.setItemMeta(taskMeta);
            }
            inv.setItem(slot,taskItem);
        }
        p.openInventory(inv);
    }
    private int taskSlot(List<Task> tasks,int taskIndex) {
        if(taskIndex<0 || taskIndex>=tasks.size()) return -1;
        Task task=tasks.get(taskIndex);
        int ordinal=0;
        for(int i=0;i<taskIndex;i++) {
            if(tasks.get(i).dimension.equals(task.dimension)) ordinal++;
        }
        int[] slots=switch(task.dimension) {
            // Overworld ma własny rząd, a Nether i End dzielą dolny rząd.
            case "NETHER" -> new int[]{37,38,39};
            case "THE_END","END" -> new int[]{41,42,43};
            default -> new int[]{20,21,22,23,24};
        };
        return ordinal<slots.length?slots[ordinal]:-1;
    }

    private int taskIndexForSlot(List<Task> tasks,int slot) {
        for(int i=0;i<tasks.size();i++) {
            if(taskSlot(tasks,i)==slot) return i;
        }
        return -1;
    }

    private String targetActionLabel(String type) {
        return switch(type) {
            case "BREAK" -> "Zniszcz / wydobądź";
            case "KILL" -> "Pokonaj";
            case "CRAFT" -> "Wytwórz";
            case "BOAT" -> "Przepłyń łodzią";
            case "BIOME" -> "Odwiedź różne biomy";
            case "BREW" -> "Odbierz uwarzone mikstury";
            case "BRUSH" -> "Odkryj znaleziska pędzlem";
            case "MUSIC" -> "Odtwórz różne płyty";
            case "GLIDE" -> "Przeleć elytrą";
            case "PLACE" -> "Postaw";
            case "PLANT" -> "Posadź";
            case "SMELT" -> "Przetop";
            case "FISH" -> "Złów";
            case "WALK" -> "Przejdź";
            case "SWIM" -> "Przepłyń";
            case "EAT" -> "Zjedz";
            case "ENCHANT" -> "Zaklnij";
            case "BREED" -> "Rozmnóż";
            case "TRADE" -> "Wymień";
            case "ANVIL" -> "Użyj kowadła";
            default -> "Cel";
        };
    }

    private String progressBar(int progress,int amount){
        int filled=Math.min(10,(int)Math.floor(10.0*progress/Math.max(1,amount)));
        return ChatColor.AQUA+"▰".repeat(filled)+ChatColor.DARK_GRAY+"▰".repeat(10-filled);
    }
    private Material taskIcon(Task t) {
        if (t.type.equals("KILL")) return switch (t.target) {
            case "ZOMBIE" -> Material.ROTTEN_FLESH;
            case "SKELETON" -> Material.BONE;
            case "SPIDER" -> Material.SPIDER_EYE;
            case "CREEPER" -> Material.GUNPOWDER;
            default -> Material.IRON_SWORD;
        };
        if (t.type.equals("WALK")) return Material.LEATHER_BOOTS;
        if (t.type.equals("FISH")) return Material.FISHING_ROD;
        if (t.type.equals("SWIM")) return Material.WATER_BUCKET;

        Material fallback = switch (t.type) {
            case "BREAK" -> Material.IRON_PICKAXE;
            case "CRAFT" -> Material.CRAFTING_TABLE;
            case "BOAT" -> Material.OAK_BOAT;
            case "BIOME" -> Material.COMPASS;
            case "BREW" -> Material.BREWING_STAND;
            case "BRUSH" -> Material.BRUSH;
            case "MUSIC" -> Material.JUKEBOX;
            case "GLIDE" -> Material.ELYTRA;
            case "PLACE" -> Material.BRICKS;
            case "PLANT" -> Material.WHEAT_SEEDS;
            case "SMELT" -> Material.FURNACE;
            case "EAT" -> Material.COOKED_BEEF;
            case "ENCHANT" -> Material.ENCHANTING_TABLE;
            case "BREED" -> Material.WHEAT;
            case "TRADE" -> Material.EMERALD;
            case "ANVIL" -> Material.ANVIL;
            default -> Material.WRITABLE_BOOK;
        };
        // Some quest targets are blocks/crops rather than inventory items.
        Material icon = switch (t.target) {
            case "CARROTS" -> Material.CARROT;
            case "POTATOES" -> Material.POTATO;
            case "BEETROOTS" -> Material.BEETROOT;
            case "CHORUS_PLANT" -> Material.CHORUS_FRUIT;
            case "AMETHYST_CLUSTER" -> Material.AMETHYST_SHARD;
            default -> material(t.target);
        };
        return icon == null || !icon.isItem() ? fallback : icon;
    }
    private ItemStack claimedTaskHead(String name,List<String> lore){
        ItemStack item=make(Material.PLAYER_HEAD,name,lore);
        SkullMeta meta=(SkullMeta)item.getItemMeta();
        PlayerProfile profile=Bukkit.createProfile(UUID.fromString("81e9cb25-3fc3-4b41-8fa6-536bf143d560"));
        profile.setProperty(new com.destroystokyo.paper.profile.ProfileProperty(
                "textures",
                "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvNDMxMmNhNDYzMmRlZjVmZmFmMmViMGQ5ZDdjYzdiNTVhNTBjNGUzOTIwZDkwMzcyYWFiMTQwNzgxZjVkZmJjNCJ9fX0="
        ));
        meta.setPlayerProfile(profile);
        item.setItemMeta(meta);
        return item;
    }
    private ItemStack make(Material mat,String name,List<String> lore){
        ItemStack item=new ItemStack(mat);ItemMeta meta=item.getItemMeta();meta.setDisplayName(name);meta.setLore(lore);item.setItemMeta(meta);return item;
    }
    private Material material(String name){try{return Material.valueOf(name);}catch(Exception e){return null;}}

    @EventHandler public void onJoin(PlayerJoinEvent e){ensureTasks(e.getPlayer());lastWalk.put(e.getPlayer().getUniqueId(),e.getPlayer().getLocation());}
    @EventHandler public void onQuit(PlayerQuitEvent e){UUID uuid=e.getPlayer().getUniqueId();lastWalk.remove(uuid);movementRemainder.remove(uuid);pigRideRemainder.remove(uuid);cache.remove(uuid);cacheDay.remove(uuid);rerollMode.remove(uuid);}
    private String normalizedBlockType(Material material) {
        String type = material.name();

        // Treat regular and deepslate ore blocks as the same ore for BREAK quests.
        // The quest counts the block-break event, not the dropped item
        // (e.g. diamond ore drops DIAMOND, not DIAMOND_ORE).
        if (type.startsWith("DEEPSLATE_") && type.endsWith("_ORE")) {
            type = type.substring("DEEPSLATE_".length());
        }

        // Kelp has a bottom block (KELP) and upper plant segments (KELP_PLANT).
        // Both represent harvested kelp for quest progress.
        return type.equals("KELP_PLANT") ? "KELP" : type;
    }

    private boolean isWoodLog(Material material) {
        String name = material.name();
        return name.endsWith("_LOG") || name.endsWith("_WOOD")
                || name.endsWith("_STEM") || name.endsWith("_HYPHAE");
    }

    private boolean isProtectedMiningBlock(Material material) {
        String name = material.name();
        return isWoodLog(material) || name.endsWith("_ORE")
                || name.equals("ANCIENT_DEBRIS") || name.equals("STONE")
                || name.equals("DEEPSLATE") || name.equals("NETHERRACK")
                || name.equals("END_STONE") || name.equals("OBSIDIAN")
                || name.equals("CRYING_OBSIDIAN") || name.equals("COBBLESTONE")
                || name.equals("COBBLED_DEEPSLATE") || name.equals("BLACKSTONE")
                || name.equals("BASALT") || name.equals("TUFF")
                || name.equals("GRANITE") || name.equals("DIORITE") || name.equals("ANDESITE");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWoodPlace(BlockPlaceEvent event) {
        if (event.isCancelled() || !isProtectedMiningBlock(event.getBlockPlaced().getType())) return;
        Location location = event.getBlockPlaced().getLocation();
        try (PreparedStatement statement = db.prepareStatement(
                "INSERT OR REPLACE INTO placed_wood_blocks(world,x,y,z,material) VALUES(?,?,?,?,?)")) {
            statement.setString(1, location.getWorld().getUID().toString());
            statement.setInt(2, location.getBlockX());
            statement.setInt(3, location.getBlockY());
            statement.setInt(4, location.getBlockZ());
            statement.setString(5, event.getBlockPlaced().getType().name());
            statement.executeUpdate();
        } catch (SQLException ex) {
            getLogger().warning("Nie udało się zapisać postawionego bloku: " + ex.getMessage());
        }
    }

    private boolean consumePlacedWoodMarker(Location location, Material brokenType) {
        String worldId = location.getWorld().getUID().toString();
        String storedMaterial = null;
        try (PreparedStatement query = db.prepareStatement(
                "SELECT material FROM placed_wood_blocks WHERE world=? AND x=? AND y=? AND z=?")) {
            query.setString(1, worldId);
            query.setInt(2, location.getBlockX());
            query.setInt(3, location.getBlockY());
            query.setInt(4, location.getBlockZ());
            try (ResultSet result = query.executeQuery()) {
                if (result.next()) storedMaterial = result.getString(1);
            }
            if (storedMaterial == null) return false;

            try (PreparedStatement delete = db.prepareStatement(
                    "DELETE FROM placed_wood_blocks WHERE world=? AND x=? AND y=? AND z=?")) {
                delete.setString(1, worldId);
                delete.setInt(2, location.getBlockX());
                delete.setInt(3, location.getBlockY());
                delete.setInt(4, location.getBlockZ());
                delete.executeUpdate();
            }
            return storedMaterial.equals(brokenType.name());
        } catch (SQLException ex) {
            getLogger().warning("Nie udało się sprawdzić postawionego bloku: " + ex.getMessage());
            // Fail closed: do not award progress when the anti-exploit check fails.
            return true;
        }
    }

    private int countKelpSegments(Block brokenBlock) {
        int count = 0;
        int maxY = brokenBlock.getWorld().getMaxHeight();
        for (int y = brokenBlock.getY(); y < maxY; y++) {
            Material type = brokenBlock.getWorld().getBlockAt(
                    brokenBlock.getX(), y, brokenBlock.getZ()).getType();
            if (type != Material.KELP && type != Material.KELP_PLANT) break;
            count++;
        }
        return Math.max(1, count);
    }

    private boolean isMatureHarvestCrop(Block block) {
        Material type = block.getType();
        if (type != Material.CARROTS && type != Material.POTATOES
                && type != Material.BEETROOTS && type != Material.WHEAT
                && type != Material.NETHER_WART) return true;
        if (!(block.getBlockData() instanceof Ageable crop)) return false;
        return crop.getAge() >= crop.getMaximumAge();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onQuestMusic(PlayerInteractEvent event) {
        if (event.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK
                || event.useInteractedBlock() == Event.Result.DENY
                || event.useItemInHand() == Event.Result.DENY
                || event.getPlayer().getGameMode() != org.bukkit.GameMode.SURVIVAL) return;
        Block block = event.getClickedBlock();
        ItemStack item = event.getItem();
        if (block == null || item == null || !item.getType().name().startsWith("MUSIC_DISC_")
                || !(block.getState() instanceof org.bukkit.block.Jukebox jukebox)
                || !jukebox.getRecord().getType().isAir()) return;
        Player player = event.getPlayer();
        Material disc = item.getType();
        String day = today();
        Bukkit.getScheduler().runTask(this, () -> {
            if (!player.isOnline() || !block.getChunk().isLoaded() || !day.equals(today())
                    || player.getWorld() != block.getWorld()
                    || !(block.getState() instanceof org.bukkit.block.Jukebox current)
                    || current.getRecord().getType() != disc || !current.isPlaying()) return;
            List<Task> active = ensureTasks(player);
            if (active.stream().noneMatch(task -> needsQuestEvent(player, task, "MUSIC", "ANY"))) return;
            try (PreparedStatement insert = db.prepareStatement("INSERT OR IGNORE INTO quest_music_plays(uuid,day,disc) VALUES(?,?,?)")) {
                insert.setString(1, player.getUniqueId().toString());
                insert.setString(2, day);
                insert.setString(3, disc.name());
                if (insert.executeUpdate() == 1) {
                    for (Task task : active) updateEvent(player, task, "MUSIC", "ANY", 1);
                }
            } catch (SQLException ex) {
                getLogger().warning("Nie udało się zapisać odtworzonej płyty: " + ex.getMessage());
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onQuestArchaeology(PlayerInteractEvent event) {
        if (event.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK
                || event.getHand() != org.bukkit.inventory.EquipmentSlot.HAND
                || event.getItem() == null || event.getItem().getType() != Material.BRUSH
                || event.getPlayer().getGameMode() != org.bukkit.GameMode.SURVIVAL) return;
        Block block = event.getClickedBlock();
        if (block == null || (block.getType() != Material.SUSPICIOUS_SAND
                && block.getType() != Material.SUSPICIOUS_GRAVEL)) return;
        Player player = event.getPlayer();
        Material original = block.getType();
        String key = block.getWorld().getUID() + ":" + block.getX() + ":" + block.getY() + ":" + block.getZ();
        UUID owner = player.getUniqueId();
        UUID previous = pendingArchaeology.putIfAbsent(key, owner);
        if (previous != null) return;
        String day = today();
        new org.bukkit.scheduler.BukkitRunnable() {
            private int checks;
            @Override public void run() {
                UUID currentOwner = pendingArchaeology.get(key);
                Player active = currentOwner == null ? null : Bukkit.getPlayer(currentOwner);
                if (++checks > 60 || !day.equals(today()) || active == null
                        || !block.getChunk().isLoaded() || active.getWorld() != block.getWorld()
                        || active.getGameMode() != org.bukkit.GameMode.SURVIVAL
                        || active.getLocation().distanceSquared(block.getLocation()) > 36
                        || active.getInventory().getItemInMainHand().getType() != Material.BRUSH) {
                    pendingArchaeology.remove(key);
                    cancel();
                    return;
                }
                if (block.getType() == original) return;
                pendingArchaeology.remove(key);
                cancel();
                Material expected = original == Material.SUSPICIOUS_SAND ? Material.SAND : Material.GRAVEL;
                if (block.getType() != expected) return;
                for (Task task : ensureTasks(active)) updateEvent(active, task, "BRUSH", "ANY", 1);
            }
        }.runTaskTimer(this, 2L, 2L);
    }

    private final Map<String, UUID> pendingArchaeology = new HashMap<>();

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onQuestBlockPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        if (player.getGameMode() != org.bukkit.GameMode.SURVIVAL) return;
        String material = event.getBlockPlaced().getType().name();
        List<Task> active = ensureTasks(player);
        if (active.stream().noneMatch(task -> needsQuestEvent(player, task, "PLACE", material)
                || needsQuestEvent(player, task, "PLANT", material))) return;
        Location location = event.getBlockPlaced().getLocation();
        try (PreparedStatement insert = db.prepareStatement("INSERT OR IGNORE INTO quest_placements(uuid,day,world,x,y,z) VALUES(?,?,?,?,?,?)")) {
            insert.setString(1, player.getUniqueId().toString());
            insert.setString(2, today());
            insert.setString(3, location.getWorld().getUID().toString());
            insert.setInt(4, location.getBlockX());
            insert.setInt(5, location.getBlockY());
            insert.setInt(6, location.getBlockZ());
            if (insert.executeUpdate() == 0) return;
        } catch (SQLException ex) {
            getLogger().warning("Nie udało się zapisać postawienia bloku: " + ex.getMessage());
            return;
        }
        for (Task task : active) {
            updateEvent(player, task, "PLACE", material, 1);
            if (material.equals("WHEAT") || material.equals("CARROTS") || material.equals("POTATOES")
                    || material.equals("BEETROOTS") || material.equals("NETHER_WART")) {
                updateEvent(player, task, "PLANT", material, 1);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true) public void onBreak(BlockBreakEvent e){
        if(e.isCancelled() || e.getPlayer().getGameMode() != org.bukkit.GameMode.SURVIVAL)return;
        Material brokenType = e.getBlock().getType();
        if (isProtectedMiningBlock(brokenType) && consumePlacedWoodMarker(e.getBlock().getLocation(), brokenType)) return;
        // Harvest quests explicitly ask for mature crops; immature plants do not count.
        if (!isMatureHarvestCrop(e.getBlock())) return;
        String type=normalizedBlockType(brokenType);
        // Breaking one kelp segment causes the whole column above it to collapse.
        // Bukkit fires one BlockBreakEvent for the player-broken block, so count
        // every kelp segment that is about to be harvested.
        int amount = (brokenType == Material.KELP || brokenType == Material.KELP_PLANT)
                ? countKelpSegments(e.getBlock()) : 1;
        updateWeekly(e.getPlayer(),"BREAK",type,amount);
        for(Task t:ensureTasks(e.getPlayer()))if(dimensionMatches(t,e.getBlock().getWorld()))
            updateEvent(e.getPlayer(),t,"BREAK",type,amount);
    }
    @EventHandler public void onKill(EntityDeathEvent e){
        Player p=e.getEntity().getKiller();if(p==null || p.getGameMode() != org.bukkit.GameMode.SURVIVAL)return;
        String type=e.getEntityType().name();
        updateWeekly(p,"KILL",type,1);
        for(Task t:ensureTasks(p))if(dimensionMatches(t,e.getEntity().getWorld()))updateEvent(p,t,"KILL",type,1);
    }
    private long countCraftedItems(Player player, Material material) {
        long total = 0;
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (item != null && item.getType() == material) total += item.getAmount();
        }
        ItemStack cursor = player.getItemOnCursor();
        if (cursor != null && cursor.getType() == material) total += cursor.getAmount();
        return total;
    }

    @EventHandler public void onCraft(CraftItemEvent e) {
        if (!(e.getWhoClicked() instanceof Player p) || e.isCancelled()) return;

        // CraftItemEvent is fired before Minecraft has completed the click.
        // Measure the real result on the next tick: this includes every item
        // produced by shift-click crafting, including ingredients pulled from
        // the player's inventory to refill the crafting grid.
        Material resultType = e.getRecipe().getResult().getType();
        long before = countCraftedItems(p, resultType);

        Bukkit.getScheduler().runTask(this, () -> {
            if (!p.isOnline() || e.isCancelled()) return;

            long after = countCraftedItems(p, resultType);
            long crafted = Math.max(0L, after - before);
            if (crafted <= 0) return;

            int count = (int) Math.min(Integer.MAX_VALUE, crafted);
            updateCraftProgress(p, resultType, count);
        });
    }


    private void updateCraftProgress(Player player, Material result, int amount) {
        if (amount <= 0) return;
        String type = result.name();
        updateWeekly(player, "CRAFT", type, amount);
        for (Task task : ensureTasks(player)) {
            updateEvent(player,task,"CRAFT",type,amount);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onQuestBrewExtract(org.bukkit.event.inventory.BrewEvent event) {
        var results = event.getResults();
        for (int slot = 0; slot < results.size(); slot++) {
            ItemStack item = results.get(slot);
            ItemStack input = event.getContents().getItem(slot);
            if (item == null || item.equals(input)
                    || !(item.getItemMeta() instanceof org.bukkit.inventory.meta.PotionMeta meta)) continue;
            meta.getPersistentDataContainer().set(new org.bukkit.NamespacedKey(this, "quest_brewed"),
                    org.bukkit.persistence.PersistentDataType.STRING, UUID.randomUUID().toString());
            item.setItemMeta(meta);
            results.set(slot, item);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onQuestPotionTake(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)
                || player.getGameMode() != org.bukkit.GameMode.SURVIVAL
                || !(event.getClickedInventory() instanceof org.bukkit.inventory.BrewerInventory)
                || event.getSlot() < 0 || event.getSlot() > 2) return;
        ItemStack item = event.getCurrentItem();
        if (item == null || !item.hasItemMeta()) return;
        org.bukkit.NamespacedKey key = new org.bukkit.NamespacedKey(this, "quest_brewed");
        String token = item.getItemMeta().getPersistentDataContainer().get(key, org.bukkit.persistence.PersistentDataType.STRING);
        if (token == null) return;
        if (event.getAction() != InventoryAction.PICKUP_ALL
                && event.getAction() != InventoryAction.MOVE_TO_OTHER_INVENTORY) return;
        String day = today();
        Bukkit.getScheduler().runTask(this, () -> {
            if (!player.isOnline() || !day.equals(today())) return;
            ItemStack cursor = player.getItemOnCursor();
            if (consumeBrewToken(cursor, key, token)) {
                player.setItemOnCursor(cursor);
            } else {
                boolean found = false;
                for (int slot = 0; slot < player.getInventory().getSize(); slot++) {
                    ItemStack stored = player.getInventory().getItem(slot);
                    if (!consumeBrewToken(stored, key, token)) continue;
                    player.getInventory().setItem(slot, stored);
                    found = true;
                    break;
                }
                if (!found) return;
            }
            for (Task task : ensureTasks(player)) updateEvent(player, task, "BREW", "ANY", 1);
        });
    }

    private boolean consumeBrewToken(ItemStack item, org.bukkit.NamespacedKey key, String token) {
        if (item == null || !item.hasItemMeta()) return false;
        var meta = item.getItemMeta();
        if (!token.equals(meta.getPersistentDataContainer().get(key, org.bukkit.persistence.PersistentDataType.STRING))) return false;
        meta.getPersistentDataContainer().remove(key);
        item.setItemMeta(meta);
        return true;
    }

    @EventHandler
    public void onFurnaceExtract(FurnaceExtractEvent event) {
        updateCraftProgress(event.getPlayer(), event.getItemType(), event.getItemAmount());
        if (event.getPlayer().getGameMode() == org.bukkit.GameMode.SURVIVAL) {
            for (Task task : ensureTasks(event.getPlayer())) updateEvent(event.getPlayer(), task, "SMELT", event.getItemType().name(), event.getItemAmount());
        }
    }

    @EventHandler
    public void onCampfireTake(PlayerInteractEvent event) {
        if (event.isCancelled() || event.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null) return;
        Material blockType = event.getClickedBlock().getType();
        if (blockType != Material.CAMPFIRE && blockType != Material.SOUL_CAMPFIRE) return;
        if (!(event.getClickedBlock().getState() instanceof org.bukkit.block.Campfire campfire)) return;

        Map<Integer, CampfireFood> readyFood = new HashMap<>();
        for (int slot = 0; slot < 4; slot++) {
            ItemStack input = campfire.getItem(slot);
            if (input == null || input.getType().isAir()) continue;
            if (campfire.getCookTime(slot) < campfire.getCookTimeTotal(slot)) continue;
            Material result = campfireResult(input.getType());
            if (result != null) readyFood.put(slot, new CampfireFood(result, input.getAmount()));
        }
        if (readyFood.isEmpty()) return;

        Player player = event.getPlayer();
        org.bukkit.block.Block campfireBlock = event.getClickedBlock();
        Bukkit.getScheduler().runTask(this, () -> {
            if (!player.isOnline() || !campfireBlock.getType().equals(blockType)) return;
            if (!(campfireBlock.getState() instanceof org.bukkit.block.Campfire after)) return;
            for (Map.Entry<Integer, CampfireFood> entry : readyFood.entrySet()) {
                int slot = entry.getKey(); CampfireFood food = entry.getValue();
                ItemStack remaining = after.getItem(slot);
                int remainingAmount = remaining != null && remaining.getType() != Material.AIR ? remaining.getAmount() : 0;
                int removed = Math.max(0, food.amount() - remainingAmount);
                if (removed > 0) updateCraftProgress(player, food.result(), removed);
            }
        });
    }

    private Material campfireResult(Material input) {
        return switch (input) {
            case BEEF -> Material.COOKED_BEEF;
            case PORKCHOP -> Material.COOKED_PORKCHOP;
            case CHICKEN -> Material.COOKED_CHICKEN;
            case MUTTON -> Material.COOKED_MUTTON;
            case RABBIT -> Material.COOKED_RABBIT;
            case COD -> Material.COOKED_COD;
            case SALMON -> Material.COOKED_SALMON;
            case POTATO -> Material.BAKED_POTATO;
            case KELP -> Material.DRIED_KELP;
            default -> null;
        };
    }
    @EventHandler public void onFish(PlayerFishEvent e){
        if(e.getState()!=PlayerFishEvent.State.CAUGHT_FISH)return;
        if (!(e.getCaught() instanceof org.bukkit.entity.Item caught)) return;
        String caughtType = caught.getItemStack().getType().name();
        updateWeekly(e.getPlayer(),"FISH",caughtType,1);
        for(Task t:ensureTasks(e.getPlayer()))
            if(dimensionMatches(t,e.getPlayer().getWorld())) updateEvent(e.getPlayer(),t,"FISH",caughtType,1);
    }
    
    @EventHandler
    public void onSleep(org.bukkit.event.player.PlayerBedEnterEvent event) {
        if (event.isCancelled()
                || event.getBedEnterResult() != org.bukkit.event.player.PlayerBedEnterEvent.BedEnterResult.OK) return;
        Player player = event.getPlayer();
        for (Task task : ensureTasks(player)) {
            if (dimensionMatches(task, player.getWorld())) updateEvent(player, task, "SLEEP", "ANY", 1);
        }
    }

    @EventHandler public void onConsume(PlayerItemConsumeEvent e){updateWeekly(e.getPlayer(),"EAT",e.getItem().getType().name(),1);for(Task t:ensureTasks(e.getPlayer()))updateEvent(e.getPlayer(),t,"EAT",e.getItem().getType().name(),1);}
    @EventHandler public void onEnchant(org.bukkit.event.enchantment.EnchantItemEvent e){updateWeekly(e.getEnchanter(),"ENCHANT","ANY",1);for(Task t:ensureTasks(e.getEnchanter()))updateEvent(e.getEnchanter(),t,"ENCHANT","ANY",1);}
    @EventHandler public void onBreed(org.bukkit.event.entity.EntityBreedEvent e){if(e.getBreeder() instanceof Player p){updateWeekly(p,"BREED",e.getEntity().getType().name(),1);for(Task t:ensureTasks(p))updateEvent(p,t,"BREED",e.getEntity().getType().name(),1);}}
    @EventHandler public void onShear(org.bukkit.event.player.PlayerShearEntityEvent e) {
        if (e.isCancelled()) return;
        int wool = e.getDrops().stream()
                .filter(drop -> drop.getType() == Material.WHITE_WOOL)
                .mapToInt(ItemStack::getAmount)
                .sum();
        if (wool <= 0) return;
        for (Task task : ensureTasks(e.getPlayer())) {
            updateEvent(e.getPlayer(), task, "SHEAR", Material.WHITE_WOOL.name(), wool);
        }
    }
    @EventHandler
    public void onAnvilResult(InventoryClickEvent event) {
        if (event.isCancelled() || !(event.getWhoClicked() instanceof Player player)
                || event.getRawSlot() != 2 || event.getView().getType() != InventoryType.ANVIL) return;
        updateWeekly(player, "ANVIL", "ANY", 1);
        for (Task task : ensureTasks(player)) updateEvent(player, task, "ANVIL", "ANY", 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerTrade(PlayerTradeEvent event) {
        if (event.isCancelled()) return;
        Player player = event.getPlayer();
        // Paper emituje zdarzenie dla wykonanej transakcji; shift-click, który
        // realizuje kilka wymian, przechodzi przez ten handler dla każdej z nich.
        updateWeekly(player, "TRADE", "ANY", 1);
        for (Task task : ensureTasks(player)) {
            updateEvent(player, task, "TRADE", "ANY", 1);
        }
    }
    private boolean movementDimensionMatches(Task task, World world, String movementType) {
        if (!"NETHER".equals(task.dimension)) return true;
        if (!"WALK".equals(movementType) && !"SWIM".equals(movementType)
                && !"RIDE".equals(movementType)) return true;
        return world.getEnvironment() == World.Environment.NETHER;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onQuestBiomeVisit(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        Location to = event.getTo(), from = event.getFrom();
        if (to == null || event instanceof PlayerTeleportEvent || player.getGameMode() != org.bukkit.GameMode.SURVIVAL) return;
        if (from.getWorld() == to.getWorld() && from.getBlockX() == to.getBlockX()
                && from.getBlockY() == to.getBlockY() && from.getBlockZ() == to.getBlockZ()) return;
        List<Task> active = ensureTasks(player);
        if (active.stream().noneMatch(task -> needsQuestEvent(player, task, "BIOME", "ANY"))) return;
        String biome = to.getBlock().getBiome().getKey().toString();
        String dimension = to.getWorld().getEnvironment().name();
        String key = today() + ":" + dimension + ":" + biome;
        if (key.equals(lastQuestBiome.put(player.getUniqueId(), key))) return;
        try (PreparedStatement insert = db.prepareStatement("INSERT OR IGNORE INTO quest_biome_visits(uuid,day,dimension,biome) VALUES(?,?,?,?)")) {
            insert.setString(1, player.getUniqueId().toString());
            insert.setString(2, today());
            insert.setString(3, dimension);
            insert.setString(4, biome);
            if (insert.executeUpdate() == 1) {
                for (Task task : active) updateEvent(player, task, "BIOME", "ANY", 1);
            }
        } catch (SQLException ex) {
            lastQuestBiome.remove(player.getUniqueId());
            getLogger().warning("Nie udało się zapisać odwiedzonego biomu: " + ex.getMessage());
        }
    }

    private final Map<UUID, String> lastQuestBiome = new HashMap<>();

    private final Map<UUID, Double> travelQuestRemainder = new HashMap<>();
    private final Map<UUID, String> travelQuestMode = new HashMap<>();

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onQuestTravel(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (event instanceof PlayerTeleportEvent || !player.isGliding()) return;
        trackQuestTravel(player, event.getFrom(), event.getTo(), "GLIDE");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onQuestBoatTravel(org.bukkit.event.vehicle.VehicleMoveEvent event) {
        if (!(event.getVehicle() instanceof org.bukkit.entity.Boat)) return;
        for (org.bukkit.entity.Entity passenger : event.getVehicle().getPassengers()) {
            if (passenger instanceof Player player) trackQuestTravel(player, event.getFrom(), event.getTo(), "BOAT");
        }
    }

    private void trackQuestTravel(Player player, Location from, Location to, String mode) {
        UUID uuid = player.getUniqueId();
        if (to == null || from.getWorld() != to.getWorld() || player.getGameMode() != org.bukkit.GameMode.SURVIVAL) {
            travelQuestRemainder.remove(uuid);
            travelQuestMode.remove(uuid);
            return;
        }
        if (!mode.equals(travelQuestMode.put(uuid, mode))) travelQuestRemainder.remove(uuid);
        double segment = mode.equals("GLIDE") ? from.distance(to) : Math.hypot(to.getX() - from.getX(), to.getZ() - from.getZ());
        if (segment <= 0 || segment > 32) return;
        double total = travelQuestRemainder.getOrDefault(uuid, 0.0) + segment;
        int blocks = (int) total;
        travelQuestRemainder.put(uuid, total - blocks);
        if (blocks > 0) for (Task task : ensureTasks(player)) updateEvent(player, task, mode, "ANY", blocks);
    }

    @EventHandler public void onQuestTravelQuit(PlayerQuitEvent event) {
        travelQuestRemainder.remove(event.getPlayer().getUniqueId());
        travelQuestMode.remove(event.getPlayer().getUniqueId());
        lastQuestBiome.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler public void onMove(PlayerMoveEvent e){
        if(e.getTo()==null)return;
        Player player=e.getPlayer();
        Location from=e.getFrom(),to=e.getTo();
        UUID uuid=player.getUniqueId();
        if(from.getWorld()!=to.getWorld()) {
            lastWalk.put(uuid,to.clone());
            movementRemainder.remove(uuid);
            pigRideRemainder.remove(uuid);
            return;
        }
        if (player.getVehicle() instanceof org.bukkit.entity.Pig) {
            double distance = Math.hypot(to.getX() - from.getX(), to.getZ() - from.getZ());
            double accumulated = pigRideRemainder.getOrDefault(uuid, 0.0) + distance;
            int blocks = (int) Math.floor(accumulated);
            pigRideRemainder.put(uuid, accumulated - blocks);
            if (blocks > 0) {
                for (Task task : ensureTasks(player)) {
                    if (dimensionMatches(task, to.getWorld())
                            && movementDimensionMatches(task, to.getWorld(), "RIDE")) {
                        updateEvent(player, task, "RIDE", "PIG", blocks);
                    }
                }
            }
        } else {
            pigRideRemainder.remove(uuid);
        }
        if(player.isInsideVehicle()||player.isFlying()||player.isGliding()) {
            lastWalk.put(uuid,to.clone());
            movementRemainder.remove(uuid);
            return;
        }
        Location previous=lastWalk.put(uuid,to.clone());
        if(previous==null||previous.getWorld()!=to.getWorld())return;
        double segment=Math.hypot(to.getX()-previous.getX(),to.getZ()-previous.getZ());
        if(segment<0.0001)return;
        double accumulated=movementRemainder.getOrDefault(uuid,0.0)+segment;
        int blocks=(int)Math.floor(accumulated);
        movementRemainder.put(uuid,accumulated-blocks);
        if(blocks<=0)return;
        boolean swimming=player.isSwimming();
        String movementType=swimming?"SWIM":"WALK";
        updateWeekly(player,movementType,"ANY",blocks);
        for(Task task:ensureTasks(player)) {
            if(dimensionMatches(task,to.getWorld())
                    && movementDimensionMatches(task,to.getWorld(),movementType)) {
                updateEvent(player,task,movementType,"ANY",blocks);
            }
        }
    }
    @EventHandler public void onInventoryClick(InventoryClickEvent e){
        if(!TITLE.equals(e.getView().getTitle()))return;
        e.setCancelled(true);if(!(e.getWhoClicked() instanceof Player p))return;
        int slot=e.getRawSlot();
        if (slot == 1) {
            WeeklyChallenge challenge = weeklyChallenge();
            try {
                int[] state = weeklyProgress(p.getUniqueId(), challenge);
                if (state[0] >= challenge.amount() && state[1] == 0) {
                    claimWeeklyReward(p);
                    open(p);
                } else {
                    openWeeklyPreview(p);
                }
            } catch (SQLException ex) {
                p.sendMessage(ChatColor.RED + "Nie udało się odczytać wyzwania tygodnia.");
            }
            return;
        }
        if(slot==3) {
            if(!rerollMode.add(p.getUniqueId())) rerollMode.remove(p.getUniqueId());
            p.sendMessage(rerollMode.contains(p.getUniqueId())
                    ?ChatColor.LIGHT_PURPLE+"Tryb przerzutu aktywny. Kliknij zadanie, które chcesz wylosować ponownie."
                    :ChatColor.GRAY+"Wyłączono tryb przerzutu.");
            open(p);
            return;
        }
        List<Task> tasks=ensureTasks(p);
        int index=taskIndexForSlot(tasks,slot);
        if(index<0 || index>=tasks.size()) return;
        Task t=tasks.get(index);
        if(rerollMode.remove(p.getUniqueId())) {
            if(t.claimed) {
                p.sendMessage(ChatColor.RED+"Nie możesz przerzucić zadania, którego nagrodę już odebrałeś.");
                open(p);
                return;
            }
            if(p.getLevel()<5) {
                p.sendMessage(ChatColor.RED+"Potrzebujesz 5 poziomów doświadczenia, aby przerzucić zadanie.");
                open(p);
                return;
            }
            Set<String> assignedToday=tasksAssignedRecently(p.getUniqueId());
            if (assignedToday == null) { p.sendMessage(ChatColor.RED+"Historia zadań jest chwilowo niedostępna."); return; }
            // Also protect against task assignments made before daily history was introduced.
            for(Task existing:tasks) {
                assignedToday.add(existing.id);
                recordTaskHistory(p.getUniqueId(),existing.id,today());
            }
            ConfigurationSection available=pool();
            List<Task> candidates=new ArrayList<>();
            String replacingDimension = t.dimension;
            Set<String> recentObjectives = recentObjectiveKeys(assignedToday);
            if(available!=null) for(String id:available.getKeys(false)) {
                if(assignedToday.contains(id)) continue;
                Task candidate=loadTask(id);
                if(candidate!=null && isTaskEnabled(candidate)
                        && !recentObjectives.contains(objectiveKey(candidate))
                        && candidate.dimension.equals(replacingDimension)) candidates.add(candidate);
            }
            if(candidates.isEmpty()) {
                p.sendMessage(ChatColor.RED+"Brak innych dostępnych zadań do wylosowania.");
                open(p);
                return;
            }
            Collections.shuffle(candidates);
            List<Task> remaining = new ArrayList<>(tasks);
            remaining.remove(index);
            remaining.removeIf(task -> !task.dimension.equals(replacingDimension));
            List<Task> sameTier = new ArrayList<>(candidates);
            sameTier.removeIf(task -> !task.difficulty.equals(t.difficulty));
            Task next=takeDiverseTask(sameTier.isEmpty() ? candidates : sameTier, remaining, List.of());
            try (PreparedStatement replace = db.prepareStatement("UPDATE player_tasks SET task_id=?,progress=0,claimed=0 WHERE uuid=? AND day=? AND task_id=? AND claimed=0")) {
                replace.setString(1,next.id);replace.setString(2,p.getUniqueId().toString());replace.setString(3,today());replace.setString(4,t.id);
                if (replace.executeUpdate()!=1) return;
            } catch (SQLException ex) { getLogger().warning(ex.getMessage()); return; }
            p.setLevel(p.getLevel()-5);
            tasks.set(index,next);
            cache.put(p.getUniqueId(),tasks);
            cacheDay.put(p.getUniqueId(),today());
            recordTaskHistory(p.getUniqueId(),next.id,today());
            p.playSound(p.getLocation(),Sound.ENTITY_EXPERIENCE_ORB_PICKUP,0.8f,1.4f);
            p.sendMessage(ChatColor.GREEN+"Wylosowano nowe zadanie za 5 poziomów XP: "+ChatColor.YELLOW+ChatColor.stripColor(next.name));
            open(p);
            return;
        }
        if(t.claimed){p.sendMessage(ChatColor.GRAY+"Ta nagroda zostala juz odebrana.");return;}
        if(t.progress<t.amount){p.sendMessage(ChatColor.RED+"To zadanie nie jest jeszcze ukonczone.");return;}
        t.claimed=true;if(!save(p.getUniqueId(),index,t)){t.claimed=false;return;}
        if(t.xp>0)p.giveExp(t.xp);
        incrementCompleted(p.getUniqueId());
        Material reward=material(t.rewardItem);
        if(reward!=null){
            ItemStack item=new ItemStack(reward,t.itemAmount);
            if(reward==Material.POTION || reward==Material.SPLASH_POTION || reward==Material.LINGERING_POTION) {
                PotionType potionType;
                try { potionType=PotionType.valueOf(t.rewardPotionType); }
                catch(IllegalArgumentException ex) { potionType=PotionType.SWIFTNESS; }
                PotionMeta potionMeta=(PotionMeta)item.getItemMeta();
                potionMeta.setBasePotionType(potionType);
                item.setItemMeta(potionMeta);
            }
            Map<Integer,ItemStack> overflow=p.getInventory().addItem(item);
            overflow.values().forEach(it->p.getWorld().dropItemNaturally(p.getLocation(),it));
        }
        p.sendMessage(ChatColor.GREEN+"Odebrano nagrodę za: "+ChatColor.RESET+t.name);
        int taskStars=t.dimension.equals("THE_END")?3:t.dimension.equals("NETHER")?2:1;
        crateSystem.awardStars(p,taskStars);
        p.sendMessage(ChatColor.GOLD+"Za zadanie otrzymujesz "+taskStars+" ★");
        for(String setDimension : List.of("OVERWORLD","NETHER","THE_END")) {
            List<Task> setTasks=tasks.stream().filter(x->x.dimension.equals(setDimension)).toList();
            if(setTasks.isEmpty() || setTasks.stream().anyMatch(x->!x.claimed)) continue;
            if(claimDailySetBonus(p,setDimension)) {
                crateSystem.awardStars(p,5);
                if(setDimension.equals("OVERWORLD")) { p.giveExp(250); updateStreak(p); }
                String label=switch(setDimension) {
                    case "NETHER" -> "kompletu Netheru";
                    case "THE_END" -> "kompletu Endu";
                    default -> "kompletu zadań dziennych";
                };
                p.sendMessage(ChatColor.GOLD+"Ukończyłeś "+label+"! Bonus: +5 ★"
                        +(setDimension.equals("OVERWORLD")?" i 250 XP.":"."));
            }
        }
        open(p);
    }
    @EventHandler public void onDrag(InventoryDragEvent e){if(TITLE.equals(e.getView().getTitle()))e.setCancelled(true);}
}