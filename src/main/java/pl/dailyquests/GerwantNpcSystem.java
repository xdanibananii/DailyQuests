package pl.dailyquests;

import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.io.File;
import java.sql.*;
import java.util.*;

public final class GerwantNpcSystem implements Listener {
    private static final String TITLE = ChatColor.DARK_GRAY + "✦ GERWANT Z RUDY: KONTRAKTY ✦";
    private static final long AMBIENT_COOLDOWN_MS = 20_000L;
    private static final int CONTRACT_COUNT = 3;

    private final DailyQuestsPlugin plugin;
    private final CrateSystem crates;
    private final Connection db;
    private final NamespacedKey npcKey;
    private final File npcFile;
    private final Random random = new Random();
    private final Set<UUID> playersInNpcRange = new HashSet<>();
    private final Map<UUID, Long> lastAmbientMessage = new HashMap<>();
    private final Map<UUID, Long> lastWarning = new HashMap<>();

    private record Template(String id, EntityType mob, int amount, int stars, int xp,
                            String name, String description) { }

    record BookReward(String enchantment, int level, int amount) { }

    private static final List<BookReward> COMMON_BOOKS = List.of(
            new BookReward("protection", 1, 1), new BookReward("sharpness", 1, 1),
            new BookReward("efficiency", 1, 1), new BookReward("unbreaking", 1, 1));
    private static final List<BookReward> UNCOMMON_BOOKS = List.of(
            new BookReward("protection", 2, 1), new BookReward("sharpness", 2, 1),
            new BookReward("efficiency", 2, 1), new BookReward("looting", 2, 1),
            new BookReward("fire_protection", 2, 1), new BookReward("depth_strider", 2, 1));
    private static final List<BookReward> RARE_BOOKS = List.of(
            new BookReward("mending", 1, 1), new BookReward("unbreaking", 3, 1),
            new BookReward("sharpness", 4, 1), new BookReward("efficiency", 4, 1),
            new BookReward("looting", 3, 1), new BookReward("protection", 3, 1));

    private static final List<Template> CONTRACT_POOL = List.of(
            new Template("zombie_horde", EntityType.ZOMBIE, 20, 1, 450, "Trupy z familoka", "Wybij te zombie, bo sie po familokach szwendajōm jak pijane utopce po karczmie. Gerwant godŏ: na pohybel truposzom!"),
            new Template("skeleton_patrol", EntityType.SKELETON, 16, 1, 450, "Kościany patrol", "Poślij szkielety nazod do grobōw, bo ino szczękają kościami i straszōm dziecioki. Wiedźmińska robota, pierōńsko sucha."),
            new Template("creeper_problem", EntityType.CREEPER, 12, 2, 650, "Zielōne pierōństwo", "Rozpraw sie z creeperami, te zielōne gizdy podchodzōm cicho jak komornik, a potem robiōm wielki BUCH. Patrz pod nogi, synek!"),
            new Template("spider_nest", EntityType.SPIDER, 16, 1, 450, "Pajōnki pod dachem", "Ubij pajōnki, bo mi pajęczynami ôplotły pół Rudy. Jak ci po plecach przelezie, to nawet medalion nie pōmoże."),
            new Template("drowned_cleanup", EntityType.DROWNED, 14, 1, 500, "Topielce z kanału", "Ubij utopce, zanim wylyzōm z wody i zacznōm marudzić jak starzy rybacy. Srebro na miecz, a ôdwagi w kabzie niy kupisz."),
            new Template("slime_business", EntityType.SLIME, 12, 1, 450, "Gluty do porzōndku", "Rozklep te gluty, bo sie mnożōm jak plotki na grubie. I pozbiyrej maź, bo jo w tym chodzić niy byda!"),
            new Template("enderman_hunt", EntityType.ENDERMAN, 8, 2, 700, "Czarne gizdy", "Ubij Endermany, czorne chachary kradnōm klamoty i znikajōm jak wypłata po sobocie. W ôczy im niy zaglōndej, chyba że chcesz kłopoty."),
            new Template("witch_hunt", EntityType.WITCH, 6, 2, 750, "Baba z kotła", "Ucisz wiedźmy, bo warzą te swoje podejrzane zupy i trujōm pół okolicy. Jak cię poczęstujōm, to nawet Jaskier nie zdōnży zaśpiywać żałobnej pieśni."),
            new Template("blaze_contract", EntityType.BLAZE, 10, 2, 800, "Płonōnce pierōny", "Ubij Blaze'y w Netherze. Te latajōnce piece grzejōm tak, że nawet smok by poszoł po zimne piwo. Nie daj sie spiyc na skwarki."),
            new Template("piglin_patrol", EntityType.PIGLIN, 12, 2, 700, "Złote chacharōki", "Ubij pigliny, te złote chacharōki majōm wiyncyj chciwości niż kupiec w Novigradzie. Jak widzōm błyskotka, to im rozum ôdlatuje."),
            new Template("hoglin_hunt", EntityType.HOGLIN, 8, 2, 850, "Kły z Netheru", "Ubij hogliny, te rogate świnie szarżujōm jak rozjuszony byk na dożynkach. Nie stōj im na drodze, bo zrobióm z ciebie kotlet."),
            new Template("phantom_night", EntityType.PHANTOM, 8, 2, 750, "Nocne zmory", "Ubij phantomy, nocne zmory żerujōm na tych, co za dugo nie śpiōm. Gerwant tyż niy śpi, ale przynajmniej nie lata nad dachem."),
            new Template("guardian_duty", EntityType.GUARDIAN, 10, 2, 900, "Ryby z kolcami", "Ubij guardiany, te kolczaste rybska pilnujōm ruin, jakby tam mioł być skarb z królewskiego kufra. Woda cię niy uratuje, synek."),
            new Template("vindicator_job", EntityType.VINDICATOR, 8, 3, 1100, "Toporowe gizdy", "Ubij vindicatorōw, toporowe gizdy z manierami gorszymi niż pijany nilfgaardczyk. Jak podniosōm topór, to niy pytaj o drugą szansa."),
            new Template("ravager_contract", EntityType.RAVAGER, 3, 3, 1500, "Rogaty taran", "Ubij ravagery, te chodzōnce tarany majōm wiyncyj pary niż lokomotywa na hucie. To robota dlo prawdziwego wiedźmina, a niy dlo pierwszego lepszego pachołka.")
    );

    private static final String[] AMBIENT_LINES = {
            "Hmm... Czuja potwora. Abo stary ôbiad. Jedno i drugie trza sprawdzić.",
            "Podejdź, synek. Robota je, a potwory same sie niy wybijōm.",
            "Widziołech gorsze rzeczy. Niyktóre nawet miały lepszy charakter.",
            "Niy godej, żeś je bohater. Pokaż, żeś je przydatny.",
            "W Rudzie godajōm, że strach mo wielkie ôczy. Potwory tyż.",
            "Jak mosz miecz, mosz robota. Jak mosz rozum, to użyj ôbu.",
            "Znowu ktoś przyszoł po zlecenie. Świat jednak niy umie sie sam posprzątać.",
            "Niy ma to jak spokojny dziyń. Szkoda, że takich niy bywo."
    };

    private static final String[] GREETINGS = {
            "Hmm... Gerwant żech je, z Rudy. Czego chcesz? Potwora trza ubić, czy ino pogoda ci niy pasuje?",
            "Witoj. Mom trzi zlecenia. Żodne niy bydzie piykne, ale przynajmniyj zapłata sie zgadzo.",
            "A, to ty. Już żech myśloł, że przyszoł poborca. Godoj, czego szukosz.",
            "Niy stój tak jak słup. Potwory czekajōm, a jo niy mom całego dnia.",
            "Słuchej, młody. Miecz sam sie niy machnie. Chcesz zarobić, to bierz sie do roboty.",
            "Świat je pełny potworōw. A jo mom pełny notes zleceń. Przypadek? Niy sōm żech tego taki pewny."
    };

    private static final String[] WARNING_LINES = {
            "Ej! Rynce precz. Mieczym machōj na potwory, niy na ludzi.",
            "Niy bij starszego. Jo żech już swoje potwory widzioł.",
            "Chcesz sie bić? Idź na cmentarz. Tam je pełno ochotnikōw.",
            "Spokojnie, synek. To niy arena. A jo niy jestem twoim treningowym manekinem.",
            "Jeszcze roz mnie szturchniesz, a dostaniesz zlecenie na same creepery."
    };

    GerwantNpcSystem(DailyQuestsPlugin plugin, CrateSystem crates) {
        this.plugin = plugin;
        this.crates = crates;
        this.db = plugin.database();
        this.npcKey = new NamespacedKey(plugin, "gerwant_npc");
        this.npcFile = new File(plugin.getDataFolder(), "gerwant_npc.yml");
        try (Statement statement = db.createStatement()) {
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS gerwant_contracts (uuid TEXT NOT NULL, day TEXT NOT NULL, slot INTEGER NOT NULL, contract_id TEXT NOT NULL, progress INTEGER NOT NULL DEFAULT 0, claimed INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(uuid,day,slot), UNIQUE(uuid,day,contract_id))");
            statement.executeUpdate("CREATE INDEX IF NOT EXISTS gerwant_contracts_history ON gerwant_contracts(uuid,day)");
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS gerwant_guaranteed_books (uuid TEXT NOT NULL, day TEXT NOT NULL, slot INTEGER NOT NULL, contract_id TEXT NOT NULL, enchantment TEXT NOT NULL, level INTEGER NOT NULL, amount INTEGER NOT NULL, PRIMARY KEY(uuid,day,slot,contract_id))");
        } catch (SQLException ex) {
            plugin.getLogger().severe("Nie można utworzyć tabeli kontraktów Gerwanta: " + ex.getMessage());
        }
        restoreNpc();
        startAmbientTask();
    }

    private String today() {
        return plugin.questDay();
    }

    private void restoreNpc() {
        if (!npcFile.exists()) return;
        YamlConfiguration yaml = NpcStateFiles.load(npcFile, plugin.getLogger());
        if (yaml == null) return;
        World world = Bukkit.getWorld(yaml.getString("world", ""));
        if (world == null || !yaml.contains("x")) return;
        Location location = new Location(world, yaml.getDouble("x"), yaml.getDouble("y"), yaml.getDouble("z"),
                (float) yaml.getDouble("yaw"), (float) yaml.getDouble("pitch"));
        world.getChunkAt(location).load();
        Entity existing = null;
        try {
            String saved = yaml.getString("uuid", "");
            if (!saved.isBlank()) existing = Bukkit.getEntity(UUID.fromString(saved));
        } catch (IllegalArgumentException ignored) { }
        List<Villager> tagged = new ArrayList<>();
        for (World loaded : Bukkit.getWorlds()) for (Entity entity : loaded.getEntities()) {
            if (entity instanceof Villager villager && villager.isValid()
                    && villager.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) tagged.add(villager);
        }
        if (!(existing instanceof Villager) || !existing.isValid()
                || !existing.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) {
            existing = tagged.stream().filter(entity -> entity.getWorld().equals(world))
                    .min(Comparator.comparingDouble(entity -> entity.getLocation().distanceSquared(location))).orElse(null);
        }
        Villager villager = existing instanceof Villager found ? found : (Villager) world.spawnEntity(location, EntityType.VILLAGER);
        configure(villager, yaml.getString("name", "Gerwant z Rudy"));
        villager.teleport(location);
        yaml.set("uuid", villager.getUniqueId().toString());
        if (save(yaml)) for (Villager duplicate : tagged)
            if (!duplicate.getUniqueId().equals(villager.getUniqueId())) duplicate.remove();
    }

    void spawnAt(Location location, java.util.function.Consumer<String> reply) {
        if (location.getWorld() == null) return;
        YamlConfiguration yaml = NpcStateFiles.load(npcFile, plugin.getLogger());
        if (yaml == null) { reply.accept(ChatColor.RED + "Nie można odczytać ustawień Gerwanta; plik pozostał bez zmian."); return; }
        findNpc(yaml); // Load the previous anchor so moving the NPC cannot leave an unloaded duplicate.
        String name = yaml.getString("name", "Gerwant z Rudy");
        Villager villager = (Villager) location.getWorld().spawnEntity(location, EntityType.VILLAGER);
        configure(villager, name);
        yaml.set("world", location.getWorld().getName());
        yaml.set("x", location.getX()); yaml.set("y", location.getY()); yaml.set("z", location.getZ());
        yaml.set("yaw", location.getYaw()); yaml.set("pitch", location.getPitch());
        yaml.set("uuid", villager.getUniqueId().toString()); yaml.set("name", name);
        if (!save(yaml)) {
            villager.remove();
            reply.accept(ChatColor.RED + "Nie udało się zapisać ustawień Gerwanta. Poprzedni NPC został zachowany.");
            return;
        }
        for (World world : Bukkit.getWorlds()) for (Entity other : world.getEntities()) {
            if (!other.getUniqueId().equals(villager.getUniqueId())
                    && other.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) other.remove();
        }
        playersInNpcRange.clear();
        reply.accept(ChatColor.GREEN + "Gerwant z Rudy już stoi na placu.");
    }

    private void configure(Villager villager, String name) {
        if (villager.isInsideVehicle()) villager.leaveVehicle();
        villager.setAI(false);
        villager.setInvulnerable(true);
        villager.setSilent(false);
        villager.setPersistent(true);
        villager.setRemoveWhenFarAway(false);
        villager.setCanPickupItems(false);
        villager.setCollidable(false);
        villager.setProfession(Villager.Profession.WEAPONSMITH);
        villager.setCustomName(ChatColor.DARK_RED + "⚔ " + ChatColor.WHITE + color(name) + ChatColor.DARK_RED + " ⚔");
        villager.setCustomNameVisible(true);
        villager.getPersistentDataContainer().set(npcKey, PersistentDataType.BYTE, (byte) 1);
    }

    boolean removeNpc() {
        YamlConfiguration yaml = NpcStateFiles.load(npcFile, plugin.getLogger());
        if (yaml == null) return false;
        findNpc(yaml);
        if (npcFile.exists() && !npcFile.delete()) {
            plugin.getLogger().warning("Nie można usunąć " + npcFile.getName());
            return false;
        }
        for (World world : Bukkit.getWorlds()) for (Entity entity : world.getEntities()) {
            if (entity.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) entity.remove();
        }
        playersInNpcRange.clear();
        return true;
    }

    void renameNpc(String name, java.util.function.Consumer<String> reply) {
        if (!npcFile.exists()) {
            reply.accept(ChatColor.RED + "Gerwant jeszcze niy stoi. Najpierw go postaw.");
            return;
        }
        YamlConfiguration yaml = NpcStateFiles.load(npcFile, plugin.getLogger());
        if (yaml == null) { reply.accept(ChatColor.RED + "Nie można odczytać ustawień Gerwanta."); return; }
        yaml.set("name", name);
        if (!save(yaml)) { reply.accept(ChatColor.RED + "Nie udało się zapisać nowej nazwy Gerwanta."); return; }
        Entity entity = findNpc(yaml);
        if (entity instanceof Villager villager) configure(villager, name);
        reply.accept(ChatColor.GREEN + "Gerwant mo teraz miano: " + color(name));
    }

    void teleport(Player player) {
        if (!npcFile.exists()) {
            player.sendMessage(ChatColor.RED + "Gerwanta jeszcze niy postawiono.");
            return;
        }
        YamlConfiguration yaml = NpcStateFiles.load(npcFile, plugin.getLogger());
        Entity entity = yaml == null ? null : findNpc(yaml);
        if (entity == null) {
            player.sendMessage(ChatColor.RED + "Niy idzie znaleźć Gerwanta.");
            return;
        }
        player.teleport(entity.getLocation());
    }

    private Entity findNpc(YamlConfiguration yaml) {
        World world = Bukkit.getWorld(yaml.getString("world", ""));
        if (world != null && yaml.contains("x")) {
            world.getChunkAt((int) Math.floor(yaml.getDouble("x")) >> 4,
                    (int) Math.floor(yaml.getDouble("z")) >> 4).load();
        }
        try {
            String saved = yaml.getString("uuid", "");
            Entity entity = saved.isBlank() ? null : Bukkit.getEntity(UUID.fromString(saved));
            return entity instanceof Villager && entity.isValid()
                    && entity.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE) ? entity : null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private boolean save(YamlConfiguration yaml) {
        return NpcStateFiles.save(yaml, npcFile, plugin.getLogger());
    }

    @EventHandler
    public void onNpcClick(PlayerInteractEntityEvent event) {
        if (!(event.getRightClicked() instanceof Villager villager)
                || !villager.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) return;
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND) return;
        Player player = event.getPlayer();
        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_TRADE, 0.8f, 0.9f);
        say(player, GREETINGS[random.nextInt(GREETINGS.length)]);
        open(player);
    }

    @EventHandler
    public void onNpcMount(EntityMountEvent event) {
        // Protect both the NPC as passenger (boats/minecarts) and as a mount.
        if (!event.getEntity().getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)
                && !event.getMount().getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) return;
        event.setCancelled(true);
    }

    @EventHandler
    public void onNpcDamage(EntityDamageEvent event) {
        if (!event.getEntity().getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) return;
        event.setCancelled(true);
        if (event instanceof EntityDamageByEntityEvent hit && hit.getDamager() instanceof Player player) {
            long now = System.currentTimeMillis();
            if (now - lastWarning.getOrDefault(player.getUniqueId(), 0L) >= 2500L) {
                lastWarning.put(player.getUniqueId(), now);
                say(player, WARNING_LINES[random.nextInt(WARNING_LINES.length)]);
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.65f, 0.8f);
            }
        }
    }

    private void startAmbientTask() {
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!npcFile.exists()) { playersInNpcRange.clear(); return; }
            YamlConfiguration yaml = NpcStateFiles.load(npcFile, plugin.getLogger());
            if (yaml == null) { playersInNpcRange.clear(); return; }
            String savedUuid = yaml.getString("uuid", "");
            if (savedUuid.isBlank()) return;
            Entity entity;
            try {
                entity = Bukkit.getEntity(UUID.fromString(savedUuid));
            } catch (IllegalArgumentException ex) {
                return;
            }
            if (!(entity instanceof Villager villager) || !villager.isValid()
                    || !villager.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) return;
            World savedWorld = Bukkit.getWorld(yaml.getString("world", ""));
            if (savedWorld == null) return;

            Location anchor = new Location(savedWorld, yaml.getDouble("x"), yaml.getDouble("y"),
                    yaml.getDouble("z"), (float) yaml.getDouble("yaw"), 0.0f);
            villager.setAI(false);
            villager.setVelocity(new Vector(0, 0, 0));
            if (villager.getWorld() != savedWorld || villager.getLocation().distanceSquared(anchor) > 0.0025) villager.teleport(anchor);
            if (villager.getWorld() != savedWorld) { playersInNpcRange.clear(); return; }

            Player nearest = null;
            double nearestDistance = Double.MAX_VALUE;
            for (Player player : savedWorld.getPlayers()) {
                double distance = player.getLocation().distanceSquared(villager.getLocation());
                if (distance < nearestDistance) {
                    nearest = player;
                    nearestDistance = distance;
                }
            }
            if (nearest != null) {
                Location npcLocation = villager.getLocation();
                Location playerLocation = nearest.getLocation();
                double dx = playerLocation.getX() - npcLocation.getX();
                double dz = playerLocation.getZ() - npcLocation.getZ();
                if (dx * dx + dz * dz > 0.0001) {
                    villager.setRotation((float) Math.toDegrees(Math.atan2(-dx, dz)), 0.0f);
                }
            }

            Set<UUID> nearbyNow = new HashSet<>();
            for (Player player : savedWorld.getPlayers()) {
                UUID playerId = player.getUniqueId();
                if (player.getLocation().distanceSquared(villager.getLocation()) > 25.0) continue;
                nearbyNow.add(playerId);
                if (playersInNpcRange.add(playerId)) {
                    long now = System.currentTimeMillis();
                    if (now - lastAmbientMessage.getOrDefault(playerId, 0L) >= AMBIENT_COOLDOWN_MS) {
                        lastAmbientMessage.put(playerId, now);
                        say(player, AMBIENT_LINES[random.nextInt(AMBIENT_LINES.length)]);
                        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.55f, 1.2f);
                    }
                }
            }
            playersInNpcRange.retainAll(nearbyNow);
        }, 20L, 10L);
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        playersInNpcRange.remove(uuid);
        lastAmbientMessage.remove(uuid);
        lastWarning.remove(uuid);
    }

    private record MobProgress(int slot, Template template, int amount, int progress) { }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMobKilled(EntityDeathEvent event) {
        Player player = event.getEntity().getKiller();
        if (player == null || player.getGameMode() != GameMode.SURVIVAL) return;
        String mob = event.getEntityType().name();
        String day = today();
        UUID uuid = player.getUniqueId();
        List<MobProgress> matching = new ArrayList<>();

        // Najpierw zamykamy odczyt, dopiero potem aktualizujemy SQLite.
        // Dzięki temu nie wykonujemy zapisu do tej samej tabeli podczas iterowania kursora.
        try (PreparedStatement query = db.prepareStatement(
                "SELECT slot,contract_id,progress FROM gerwant_contracts WHERE uuid=? AND day=? AND claimed=0")) {
            query.setString(1, uuid.toString());
            query.setString(2, day);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    Template template = template(rows.getString("contract_id"));
                    int progress = rows.getInt("progress");
                    int slot = rows.getInt("slot");
                    Contract generated = template == null ? null : new Contract(template, slot, uuid, day);
                    if (generated != null && available(template) && template.mob().name().equals(mob) && progress < generated.amount) {
                        matching.add(new MobProgress(slot, template, generated.amount, progress));
                    }
                }
            }
        } catch (SQLException ex) {
            plugin.getLogger().warning("Nie udało się odczytać kontraktu Gerwanta: " + ex.getMessage());
            return;
        }

        for (MobProgress target : matching) {
            int updated;
            try (PreparedStatement update = db.prepareStatement(
                    "UPDATE gerwant_contracts SET progress=MIN(progress+1, ?) WHERE uuid=? AND day=? AND slot=? AND contract_id=? AND claimed=0 AND progress<?")) {
                update.setInt(1, target.amount());
                update.setString(2, uuid.toString());
                update.setString(3, day);
                update.setInt(4, target.slot());
                update.setString(5, target.template().id());
                update.setInt(6, target.amount());
                updated = update.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().warning("Nie udało się zapisać postępu kontraktu Gerwanta: " + ex.getMessage());
                continue;
            }
            if (updated != 1) continue;

            int after = Math.min(target.amount(), target.progress() + 1);
            if (after >= target.amount()) {
                say(player, "No! " + target.template().name() + " załatwione. Wpadnij po zapłata, ino niy zgub drogi.");
                player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.65f, 1.1f);
            } else if (after == 1 || after % 5 == 0) {
                player.sendMessage(ChatColor.DARK_RED + "Gerwant » " + ChatColor.GRAY
                        + target.template().name() + ": " + after + "/" + target.amount() + ". Niy obijaj sie.");
            }
        }
    }

    private String todayContractDay() {
        return today();
    }

    private Template template(String id) {
        for (Template template : CONTRACT_POOL) if (template.id().equals(id)) return template;
        return null;
    }

    private static boolean requiresNether(Template template) {
        return switch (template.mob()) {
            case BLAZE, PIGLIN, HOGLIN -> true;
            default -> false;
        };
    }

    private boolean available(Template template) {
        return !requiresNether(template) || plugin.isDimensionEnabled("NETHER");
    }

    private List<Contract> getContracts(Player player, String day) {
        UUID uuid = player.getUniqueId();
        Map<Integer, Contract> assigned = new TreeMap<>();
        try (PreparedStatement query = db.prepareStatement(
                "SELECT slot,contract_id,progress,claimed FROM gerwant_contracts WHERE uuid=? AND day=? ORDER BY slot")) {
            query.setString(1, uuid.toString());
            query.setString(2, day);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    Template template = template(rows.getString("contract_id"));
                    int slot = rows.getInt("slot");
                    if (template == null || slot < 0 || slot >= CONTRACT_COUNT) continue;
                    Contract contract = new Contract(template, slot, uuid, day);
                    contract.progress = rows.getInt("progress");
                    contract.claimed = rows.getInt("claimed") == 1;
                    assigned.put(contract.slot, contract);
                }
            }
        } catch (SQLException ex) {
            plugin.getLogger().warning("Nie udało się odczytać kontraktów Gerwanta: " + ex.getMessage());
            return new ArrayList<>();
        }

        Set<String> recent = new HashSet<>();
        try (PreparedStatement history = db.prepareStatement(
                "SELECT DISTINCT contract_id FROM gerwant_contracts WHERE uuid=? AND day>=date(?, '-14 days')")) {
            history.setString(1, uuid.toString());
            history.setString(2, day);
            try (ResultSet rows = history.executeQuery()) {
                while (rows.next()) recent.add(rows.getString(1));
            }
        } catch (SQLException ex) {
            plugin.getLogger().warning("Nie udało się odczytać historii kontraktów Gerwanta: " + ex.getMessage());
            return applyBookGuarantee(uuid, day, assigned.values());
        }

        Set<String> used = new HashSet<>();
        assigned.values().forEach(contract -> used.add(contract.template.id()));
        List<Template> candidates = new ArrayList<>(CONTRACT_POOL);
        candidates.removeIf(template -> !available(template) || used.contains(template.id()) || recent.contains(template.id()));
        Collections.shuffle(candidates);
        if (candidates.size() < CONTRACT_COUNT - assigned.size()) {
            candidates = new ArrayList<>(CONTRACT_POOL);
            candidates.removeIf(template -> !available(template) || used.contains(template.id()));
            Collections.shuffle(candidates);
        }

        for (int slot = 0; slot < CONTRACT_COUNT; slot++) {
            if (assigned.containsKey(slot) || candidates.isEmpty()) continue;
            Template selected = candidates.remove(0);
            try (PreparedStatement insert = db.prepareStatement(
                    "INSERT OR IGNORE INTO gerwant_contracts(uuid,day,slot,contract_id,progress,claimed) VALUES(?,?,?,?,0,0)")) {
                insert.setString(1, uuid.toString());
                insert.setString(2, day);
                insert.setInt(3, slot);
                insert.setString(4, selected.id());
                if (insert.executeUpdate() == 1) assigned.put(slot, new Contract(selected, slot, uuid, day));
            } catch (SQLException ex) {
                plugin.getLogger().warning("Nie udało się przydzielić kontraktu Gerwanta: " + ex.getMessage());
            }
        }
        return applyBookGuarantee(uuid, day, assigned.values());
    }

    private List<Contract> applyBookGuarantee(UUID player, String day, Collection<Contract> assigned) {
        List<Contract> contracts = new ArrayList<>(assigned);
        try {
            restoreGuaranteedBooks(player, day, contracts);
            // A book already earned today fulfils the guarantee even after a dimension is disabled.
            if (contracts.stream().anyMatch(contract -> contract.bookReward != null
                    && (contract.claimed || available(contract.template)))) return contracts;
            Contract selected = contracts.stream().filter(contract -> !contract.claimed && available(contract.template))
                    .min(Comparator.comparing((Contract contract) -> requiresNether(contract.template))
                            .thenComparingInt(contract -> contract.slot))
                    .orElse(null);
            if (selected == null) return contracts;
            if (!db.getAutoCommit()) throw new SQLException("Księga Gerwanta wymaga zakończenia poprzedniej transakcji");
            BookReward book = selected.guaranteedBook;
            try (PreparedStatement insert = db.prepareStatement(
                    "INSERT OR IGNORE INTO gerwant_guaranteed_books(uuid,day,slot,contract_id,enchantment,level,amount) "
                            + "SELECT uuid,day,slot,contract_id,?,?,? FROM gerwant_contracts WHERE uuid=? AND day=? AND slot=? AND contract_id=? AND claimed=0")) {
                insert.setString(1, book.enchantment()); insert.setInt(2, book.level()); insert.setInt(3, book.amount());
                insert.setString(4, player.toString()); insert.setString(5, day); insert.setInt(6, selected.slot);
                insert.setString(7, selected.template.id());
                insert.executeUpdate();
            }
            // Read back committed data so both the menu and the claim use the same persistent reward.
            restoreGuaranteedBooks(player, day, contracts);
            if (selected.bookReward == null) throw new SQLException("Nie zapisano gwarantowanej księgi Gerwanta");
            return contracts;
        } catch (SQLException ex) {
            plugin.getLogger().warning("Nie udało się odczytać lub zapisać gwarantowanej księgi Gerwanta: " + ex.getMessage());
            return new ArrayList<>();
        }
    }

    private void restoreGuaranteedBooks(UUID player, String day, List<Contract> contracts) throws SQLException {
        try (PreparedStatement query = db.prepareStatement(
                "SELECT slot,contract_id,enchantment,level,amount FROM gerwant_guaranteed_books WHERE uuid=? AND day=?")) {
            query.setString(1, player.toString()); query.setString(2, day);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    int slot = rows.getInt("slot");
                    String id = rows.getString("contract_id");
                    for (Contract contract : contracts) {
                        if (contract.slot == slot && contract.template.id().equals(id) && contract.bookReward == null) {
                            contract.bookReward = new BookReward(rows.getString("enchantment"), rows.getInt("level"), rows.getInt("amount"));
                            break;
                        }
                    }
                }
            }
        }
    }

    private static final class Contract {
        final Template template;
        final int slot;
        int progress;
        boolean claimed;
        final int amount;
        final int xp;
        BookReward bookReward;
        final BookReward guaranteedBook;

        Contract(Template template, int slot, UUID playerId, String day) {
            this.template = template;
            this.slot = slot;
            Random roll = new Random(Objects.hash(playerId, day, slot, template.id()));
            int tier = switch (template.mob()) {
                case ZOMBIE, SKELETON, SPIDER, SLIME -> 1;
                case DROWNED, CREEPER, PHANTOM, PIGLIN -> 2;
                case ENDERMAN, WITCH, BLAZE, HOGLIN, GUARDIAN -> 3;
                case VINDICATOR -> 4;
                case RAVAGER -> 5;
                default -> 2;
            };
            int min = Math.max(2, template.amount() / 2);
            int max = Math.max(min, template.amount() + Math.max(1, template.amount() / 3));
            this.amount = min + roll.nextInt(max - min + 1);
            int perMob = switch (tier) {
                case 1 -> 18 + roll.nextInt(13);
                case 2 -> 28 + roll.nextInt(18);
                case 3 -> 42 + roll.nextInt(24);
                // Vindicator: 51-91 XP per mob, so 5 = 255-455 XP and 10 = 510-910 XP.
                case 4 -> 51 + roll.nextInt(41);
                default -> 85 + roll.nextInt(46);
            };
            double rewardVariance = tier == 4 ? 1.0 : 0.85 + roll.nextDouble() * 0.40;
            this.xp = Math.max(80, (int) Math.round(amount * perMob * rewardVariance));
            int chance = switch (tier) { case 1 -> 12; case 2 -> 22; case 3 -> 38; case 4 -> 55; default -> 72; };
            chance = Math.min(85, chance + Math.max(0, amount - min) * 2);
            boolean hasBook = roll.nextInt(100) < chance;
            List<BookReward> pool = tier <= 2 ? COMMON_BOOKS : tier == 3 ? UNCOMMON_BOOKS : RARE_BOOKS;
            this.guaranteedBook = pool.get(roll.nextInt(pool.size()));
            this.bookReward = hasBook ? guaranteedBook : null;
        }
    }

    private static final class ContractMenu implements InventoryHolder {
        final UUID owner;
        final String day;
        final Map<Integer, String> ids = new HashMap<>();
        final Map<Integer, BookReward> books = new HashMap<>();
        Inventory inventory;
        ContractMenu(UUID owner, String day) { this.owner = owner; this.day = day; }
        @Override public Inventory getInventory() { return inventory; }
    }

    private void open(Player player) {
        String day = todayContractDay();
        List<Contract> contracts = getContracts(player, day);
        ContractMenu menu = new ContractMenu(player.getUniqueId(), day);
        Inventory inventory = Bukkit.createInventory(menu, 27, TITLE);
        menu.inventory = inventory;
        ItemStack frame = item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        ItemStack accent = item(Material.RED_STAINED_GLASS_PANE, " ", List.of());
        for (int slot = 0; slot < 27; slot++) inventory.setItem(slot, frame);
        for (int slot = 0; slot < 9; slot++) {
            inventory.setItem(slot, accent);
            inventory.setItem(18 + slot, accent);
        }
        inventory.setItem(4, item(Material.WRITABLE_BOOK, ChatColor.DARK_RED + "⚔ KONTRAKTY GERWANTA ⚔",
                List.of(ChatColor.GRAY + "Trzi zlecenia na dzisiej.", ChatColor.GRAY + "Każde rozliczosz osobno.",
                        ChatColor.DARK_GRAY + "Nowe kontrakty po północy.")));

        int[] infoSlots = {10, 13, 16};
        int[] claimSlots = {19, 22, 25};
        for (Contract contract : contracts) {
            Template template = contract.template;
            int index = contract.slot;
            menu.ids.put(index, template.id());
            menu.books.put(index, contract.bookReward);
            Material icon = Material.matchMaterial(template.mob().name() + "_SPAWN_EGG");
            if (icon == null) icon = Material.PAPER;
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + template.description());
            lore.add("");
            lore.add(ChatColor.GRAY + "Cel: " + ChatColor.WHITE + contract.amount + " × " + pretty(template.mob()));
            lore.add(ChatColor.GRAY + "Postęp: " + (contract.progress >= contract.amount ? ChatColor.GREEN : ChatColor.YELLOW)
                    + Math.min(contract.progress, contract.amount) + ChatColor.GRAY + "/" + contract.amount);
            lore.add("");
            lore.add(ChatColor.GOLD + "Nagroda: " + template.stars() + " ★");
            lore.add(ChatColor.GREEN + "+" + contract.xp + " XP");
            if (contract.bookReward != null) lore.add(ChatColor.LIGHT_PURPLE + "Księga: "
                    + enchantmentName(contract.bookReward.enchantment()) + " " + roman(contract.bookReward.level()));
            else lore.add(ChatColor.GRAY + "Dodatkowa księga: brak");
            inventory.setItem(infoSlots[index], item(icon, ChatColor.GOLD + template.name(), lore));

            if (!available(template)) {
                inventory.setItem(claimSlots[index], item(Material.GRAY_DYE, ChatColor.RED + "NETHER WYŁĄCZONY",
                        List.of(ChatColor.GRAY + "Kontrakt i postęp są zachowane.", ChatColor.GRAY + "Wróć po włączeniu Netheru.")));
            } else if (contract.claimed) {
                inventory.setItem(claimSlots[index], item(Material.GRAY_DYE, ChatColor.DARK_GRAY + "ODEBRANO",
                        List.of(ChatColor.GRAY + "Ten kontrakt je już rozliczony.")));
            } else if (contract.progress >= contract.amount) {
                inventory.setItem(claimSlots[index], item(Material.LIME_DYE, ChatColor.GREEN + "ODBIERZ NAGRODĘ",
                        List.of(ChatColor.GRAY + "Kliknij, coby odebrać zapłatę.",
                                ChatColor.GOLD.toString() + template.stars() + " ★", ChatColor.GREEN.toString() + contract.xp + " XP",
                                contract.bookReward != null
                                        ? ChatColor.LIGHT_PURPLE + "Księga: " + enchantmentName(contract.bookReward.enchantment())
                                                + " " + roman(contract.bookReward.level())
                                        : ChatColor.GRAY + "Dodatkowa księga: brak")));
            } else {
                inventory.setItem(claimSlots[index], item(Material.GRAY_DYE, ChatColor.RED + "JESZCZE NIE GOTOWE",
                        List.of(ChatColor.GRAY + "Wróć, jak bydzie " + contract.amount + " ubitych.")));
            }
        }
        player.openInventory(inventory);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof ContractMenu menu)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || !menu.owner.equals(player.getUniqueId())) return;
        if (!menu.day.equals(todayContractDay())) {
            say(player, "To już nowy dziyń. Pokazuja aktualne kontrakty.");
            open(player);
            return;
        }
        int slot = event.getRawSlot();
        int contractSlot = switch (slot) {
            case 19 -> 0;
            case 22 -> 1;
            case 25 -> 2;
            default -> -1;
        };
        if (contractSlot < 0) return;
        String day = menu.day;
        List<Contract> contracts = getContracts(player, day);
        Contract contract = contracts.stream().filter(value -> value.slot == contractSlot).findFirst().orElse(null);
        if (contract == null || !Objects.equals(menu.ids.get(contractSlot), contract.template.id())) {
            say(player, "Niy mom teraz dlo ciebie tego zlecenia. Sprōbuj za chwila.");
            open(player);
            return;
        }
        if (!Objects.equals(menu.books.get(contractSlot), contract.bookReward)) {
            say(player, "Sprawdź jeszcze roz nagroda tego zlecenia. Pokazuja aktualny zestaw.");
            open(player);
            return;
        }
        if (!available(contract.template)) {
            say(player, "Nether je wyłączony. Zlecenie i twój postęp poczekajōm.");
            return;
        }
        if (contract.claimed) {
            say(player, "Za to żech ci już zapłaciōł. Niy bydymy płacić dwa razy.");
            open(player);
            return;
        }
        if (contract.progress < contract.amount) {
            say(player, "Jeszcze robota niy skończōno. " + contract.progress + " z " + contract.amount + ". Do mie wrōć, jak bydzie gotowe.");
            open(player);
            return;
        }
        ItemStack book;
        try {
            book = contract.bookReward == null ? null : enchantedBook(contract.bookReward);
            if (contract.bookReward != null && book == null) throw new IllegalStateException("Nie udało się przygotować księgi");
            if (book != null) {
                Inventory simulation = Bukkit.createInventory(null, 36);
                simulation.setContents(cloneStorage(player.getInventory().getStorageContents()));
                if (!simulation.addItem(book.clone()).isEmpty()) {
                    say(player, "Zwolnij miejsce na księga, zanim ci zapłaca.");
                    return;
                }
            }
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("Nie udało się przygotować nagrody Gerwanta: " + ex.getMessage());
            player.sendMessage(ChatColor.RED + "Nagroda jest chwilowo niedostępna. Kontrakt pozostaje do odbioru.");
            return;
        }
        ItemStack[] before = cloneStorage(player.getInventory().getStorageContents());
        int beforeLevel = player.getLevel(), beforeTotal = player.getTotalExperience();
        float beforeExp = player.getExp();
        try {
            if (!GerwantRewardStore.claim(db, plugin.getLogger(), player.getUniqueId(), day, contractSlot,
                    contract.template.id(), contract.amount, contract.template.stars(), () -> {
                        if (book != null && !player.getInventory().addItem(book).isEmpty())
                            throw new IllegalStateException("Ekwipunek nie pomieścił księgi");
                        player.giveExp(contract.xp);
                    }, () -> {
                        player.getInventory().setStorageContents(before);
                        player.setLevel(beforeLevel); player.setExp(beforeExp); player.setTotalExperience(beforeTotal);
                    })) {
                say(player, "Coś tu niy pasuje. Sprawdź zlecenie jeszcze roz.");
                open(player);
                return;
            }
        } catch (SQLException | RuntimeException ex) {
            plugin.getLogger().warning("Nie udało się rozliczyć kontraktu Gerwanta: " + ex.getMessage());
            player.sendMessage(ChatColor.RED + "Nie udało się odebrać nagrody. Spróbuj ponownie.");
            return;
        }
        player.sendMessage(ChatColor.GOLD + "★ +" + contract.template.stars() + " gwiazdek! Saldo: "
                + crates.getStars(player.getUniqueId()) + " ★");
        say(player, "Robota zrobiono. Potwōr martwy, zapłata twoja. Tak sie robi interesy.");
        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_YES, 0.8f, 0.9f);
        open(player);
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ContractMenu) event.setCancelled(true);
    }

    private static ItemStack[] cloneStorage(ItemStack[] contents) {
        ItemStack[] copy = new ItemStack[contents.length];
        for (int i = 0; i < contents.length; i++) copy[i] = contents[i] == null ? null : contents[i].clone();
        return copy;
    }

    private void say(Player player, String message) {
        player.sendMessage(ChatColor.DARK_RED + "Gerwant z Rudy" + ChatColor.DARK_GRAY + " » "
                + ChatColor.WHITE + message);
    }

    private ItemStack item(Material material, String name, List<String> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        meta.setDisplayName(name);
        meta.setLore(lore);
        stack.setItemMeta(meta);
        return stack;
    }

    ItemStack enchantedBook(BookReward reward) {
        org.bukkit.enchantments.Enchantment enchantment = org.bukkit.enchantments.Enchantment.getByKey(
                NamespacedKey.minecraft(reward.enchantment()));
        if (enchantment == null) {
            plugin.getLogger().warning("Nie znaleziono zaklęcia dla nagrody Gerwanta: " + reward.enchantment());
            return null;
        }
        ItemStack book = new ItemStack(Material.ENCHANTED_BOOK, reward.amount());
        EnchantmentStorageMeta meta = (EnchantmentStorageMeta) book.getItemMeta();
        meta.addStoredEnchant(enchantment, reward.level(), true);
        meta.setDisplayName(ChatColor.LIGHT_PURPLE + "Księga: " + enchantmentName(reward.enchantment())
                + " " + roman(reward.level()));
        book.setItemMeta(meta);
        return book;
    }

    private String enchantmentName(String key) {
        return switch (key) {
            case "protection" -> "Ochrona";
            case "looting" -> "Grabież";
            case "unbreaking" -> "Niezniszczalność";
            case "fire_protection" -> "Ochrona przed ogniem";
            case "sharpness" -> "Ostrość";
            case "depth_strider" -> "Wędrowiec głębin";
            case "efficiency" -> "Wydajność";
            case "mending" -> "Naprawa";
            default -> key;
        };
    }

    private String roman(int level) {
        return switch (level) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            case 5 -> "V";
            default -> Integer.toString(level);
        };
    }

    private String pretty(EntityType type) {
        StringJoiner out = new StringJoiner(" ");
        for (String part : type.name().toLowerCase(Locale.ROOT).split("_")) {
            out.add(Character.toUpperCase(part.charAt(0)) + part.substring(1));
        }
        return out.toString();
    }

    private String color(String value) {
        return ChatColor.translateAlternateColorCodes('&', value == null ? "" : value);
    }
}
