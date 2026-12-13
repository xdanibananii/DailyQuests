package pl.dailyquests;

import org.bukkit.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.block.Container;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;
import org.bukkit.NamespacedKey;

import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;

public final class QuestNpcSystem implements Listener {
    private static final String TITLE = ChatColor.DARK_GRAY + "✦ " + ChatColor.DARK_GREEN + "KSIĘGA KONTRAKTÓW" + ChatColor.DARK_GRAY + " ✦";
    private final DailyQuestsPlugin plugin;
    private final CrateSystem crates;
    private final Connection db;
    private final NamespacedKey npcKey;
    private final File npcFile;
    private final File questsFile;
    private final Random random = new Random();
    private YamlConfiguration poolCache;
    private long poolModified = Long.MIN_VALUE;
    private long poolLength = Long.MIN_VALUE;
    private boolean schemaReady;
    private final Set<UUID> playersInNpcRange = new HashSet<>();
    private final Map<UUID, Long> lastAmbientMessage = new HashMap<>();
    private static final long AMBIENT_COOLDOWN_MS = 20_000L;
    private final Map<UUID, Long> lastWarning = new HashMap<>();
    private static final String[] AMBIENT_LINES = {
            "Ach, wędrowcze... każda wielka przygoda zaczyna się od małego zlecenia.",
            "Pamiętaj, młody człowieku: cierpliwość jest cenniejsza niż diamenty.",
            "Mam przeczucie, że los szykuje dla ciebie interesujące zadanie.",
            "Przez te wszystkie lata nauczyłem się jednego: zawsze warto mieć fach w ręku.",
            "Szukasz zajęcia? Być może znajdzie się coś, co będzie wymagało twoich umiejętności.",
            "Nie lekceważ drobnych przysług. Z nich rodzą się wielkie historie.",
            "Świat pełen jest skarbów, ale prawdziwą wartość ma dobrze wykonana praca.",
            "Ho, ho... mam kilka spraw do załatwienia. Zajrzyj do mnie, gdy będziesz gotów.",
            "Wędrowałem po wielu krainach i powiadam ci: każda z nich potrzebuje pomocnych dłoni.",
            "Jeśli szukasz uczciwej zapłaty, być może trafiłeś pod właściwy adres.",
            "Dawniej sam przemierzałem te szlaki. Dziś wolę powierzać zadania młodszym.",
            "Roztropny podróżnik nigdy nie odrzuca okazji do zdobycia doświadczenia."
    };

    private static final class Contract {
        String id, name, description, material, dimension, day;
        int amount, stars, xp, delivered, slot;
        boolean claimed;
    }

    private static final class ContractMenu implements InventoryHolder {
        final UUID playerId;
        final String day;
        final Map<Integer, String> questIds = new HashMap<>();
        private Inventory inventory;

        ContractMenu(UUID playerId, String day, List<Contract> contracts) {
            this.playerId = playerId;
            this.day = day;
            for (Contract contract : contracts) questIds.put(contract.slot, contract.id);
        }

        @Override public Inventory getInventory() { return inventory; }
    }

    QuestNpcSystem(DailyQuestsPlugin plugin, CrateSystem crates) {
        this.plugin = plugin;
        this.crates = crates;
        this.db = plugin.database();
        this.npcKey = new NamespacedKey(plugin, "quest_giver");
        this.npcFile = new File(plugin.getDataFolder(), "quest_npc.yml");
        this.questsFile = new File(plugin.getDataFolder(), "npc_quests.yml");
        try {
            initializeSchema(db);
            schemaReady = true;
        } catch (SQLException ex) {
            plugin.getLogger().severe("Nie mozna utworzyc tabeli kontraktow NPC: " + ex.getMessage());
        }
        loadDefaultPool();
        restoreNpc();
        startAmbientTask();
    }

    static void initializeSchema(Connection connection) throws SQLException {
        if (!connection.getAutoCommit()) throw new SQLException("Kontrakty wymagają własnej transakcji migracji");
        connection.setAutoCommit(false);
        boolean transactionFinished = false;
        try (Statement st = connection.createStatement()) {
            st.executeUpdate("CREATE TABLE IF NOT EXISTS npc_contracts (uuid TEXT NOT NULL, day TEXT NOT NULL, slot INTEGER NOT NULL, quest_id TEXT NOT NULL, claimed INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(uuid,day,slot))");
            boolean hasSlot = false;
            try (ResultSet columns = st.executeQuery("PRAGMA table_info(npc_contracts)")) {
                while (columns.next()) if ("slot".equalsIgnoreCase(columns.getString("name"))) hasSlot = true;
            }
            if (!hasSlot) {
                st.executeUpdate("ALTER TABLE npc_contracts RENAME TO npc_contracts_legacy");
                st.executeUpdate("CREATE TABLE npc_contracts (uuid TEXT NOT NULL, day TEXT NOT NULL, slot INTEGER NOT NULL, quest_id TEXT NOT NULL, claimed INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(uuid,day,slot))");
                st.executeUpdate("INSERT INTO npc_contracts(uuid,day,slot,quest_id,claimed) SELECT uuid,day,0,quest_id,claimed FROM npc_contracts_legacy");
                st.executeUpdate("DROP TABLE npc_contracts_legacy");
            }
            st.executeUpdate("CREATE UNIQUE INDEX IF NOT EXISTS npc_contracts_unique_quest ON npc_contracts(uuid,day,quest_id)");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS npc_contract_history (uuid TEXT NOT NULL, day TEXT NOT NULL, quest_id TEXT NOT NULL, PRIMARY KEY(uuid,day,quest_id))");
            st.executeUpdate("INSERT OR IGNORE INTO npc_contract_history SELECT uuid,day,quest_id FROM npc_contracts");
            st.executeUpdate("CREATE TRIGGER IF NOT EXISTS npc_contract_history_insert AFTER INSERT ON npc_contracts BEGIN INSERT OR IGNORE INTO npc_contract_history(uuid,day,quest_id) VALUES(NEW.uuid,NEW.day,NEW.quest_id); END");
            st.executeUpdate("CREATE TRIGGER IF NOT EXISTS npc_contract_history_update AFTER UPDATE OF quest_id ON npc_contracts BEGIN INSERT OR IGNORE INTO npc_contract_history(uuid,day,quest_id) VALUES(OLD.uuid,OLD.day,OLD.quest_id); INSERT OR IGNORE INTO npc_contract_history(uuid,day,quest_id) VALUES(NEW.uuid,NEW.day,NEW.quest_id); END");
            connection.commit();
            transactionFinished = true;
        } catch (SQLException ex) {
            try { connection.rollback(); transactionFinished = true; }
            catch (SQLException rollbackFailure) { ex.addSuppressed(rollbackFailure); }
            throw ex;
        } finally {
            if (transactionFinished) connection.setAutoCommit(true);
        }
    }


    private void restoreNpc() {
        if (!npcFile.exists()) return;
        YamlConfiguration yaml = NpcStateFiles.load(npcFile, plugin.getLogger());
        if (yaml == null || !loadSavedNpcChunk(yaml)) return;
        World world = Bukkit.getWorld(yaml.getString("world", ""));
        if (world == null) return;
        Location location = new Location(world, yaml.getDouble("x"), yaml.getDouble("y"), yaml.getDouble("z"),
                (float) yaml.getDouble("yaw"), (float) yaml.getDouble("pitch"));
        Entity existing = findNpc(yaml);
        if (existing == null) existing = world.getEntities().stream()
                .filter(entity -> entity instanceof Villager && entity.isValid()
                        && entity.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE))
                .min(Comparator.comparingDouble(entity -> entity.getLocation().distanceSquared(location))).orElse(null);
        boolean spawned = existing == null;
        Villager villager = existing instanceof Villager found ? found : (Villager) world.spawnEntity(location, EntityType.VILLAGER);
        if (!villager.isValid()) {
            plugin.getLogger().warning("Odtworzenie Michaiła zostało anulowane; zachowano poprzedni zapis NPC.");
            return;
        }
        configure(villager, yaml.getString("name", "Michaił Łomonosow"));
        villager.teleport(location);
        yaml.set("uuid", villager.getUniqueId().toString());
        if (saveNpc(yaml)) removeOtherNpcs(villager.getUniqueId());
        else if (spawned) villager.remove();
    }

    private void loadDefaultPool() {
        if (!questsFile.exists()) {
            plugin.saveResource("npc_quests.yml", false);
        }
        YamlConfiguration defaults = new YamlConfiguration();
        try (InputStreamReader reader = new InputStreamReader(
                Objects.requireNonNull(plugin.getResource("npc_quests.yml")), StandardCharsets.UTF_8)) {
            defaults.load(reader);
        } catch (Exception ex) {
            plugin.getLogger().warning("Nie udało się wczytać domyślnych kontraktów: " + ex.getMessage());
            return;
        }
        try {
            ContractPoolMigration.Result result = ContractPoolMigration.migrate(questsFile.toPath(), defaults);
            if (result.changed()) {
                plugin.getLogger().info("Zaktualizowano pulę kontraktów Michaiła: dodano " + result.added()
                        + ", wycofano rozpoznane stare definicje " + result.retired()
                        + ", uzupełniono metadane " + result.metadataUpdated()
                        + "; własne wpisy zachowano, a oryginał zapisano w npc_quests.pre-safe-merge.yml.");
            }
        } catch (Exception ex) {
            plugin.getLogger().warning("Nie zmieniono puli kontraktów: nie można bezpiecznie zaktualizować npc_quests.yml: " + ex.getMessage());
        }
    }

    private String today() { return plugin.questDay(); }

    private YamlConfiguration quests() {
        long modified = questsFile.lastModified(), length = questsFile.length();
        if (poolCache == null || modified != poolModified || length != poolLength) {
            YamlConfiguration loaded = new YamlConfiguration();
            try {
                loaded.load(questsFile);
                if (loaded.getConfigurationSection("contracts") == null)
                    throw new IllegalArgumentException("Brak poprawnej sekcji contracts");
                poolCache = loaded;
            } catch (Exception ex) {
                plugin.getLogger().warning("Nie udało się odczytać puli kontraktów; zachowano poprzednią: " + ex.getMessage());
                if (poolCache == null) poolCache = new YamlConfiguration();
            }
            poolModified = modified;
            poolLength = length;
        }
        return poolCache;
    }

    private Contract readContract(String id) {
        ConfigurationSection section = quests().getConfigurationSection("contracts." + id);
        if (section == null) return null;
        try {
            Contract c = new Contract();
            c.id = id;
            c.name = color(section.getString("name", id));
            c.description = color(section.getString("description", ""));
            String materialName = section.getString("item", "LEATHER").toUpperCase(Locale.ROOT);
            if ("SCUTE".equals(materialName)) materialName = "TURTLE_SCUTE";
            if ("CHAIN".equals(materialName)) materialName = "IRON_CHAIN";
            Material material = Material.valueOf(materialName);
            if (!material.isItem() || material.isAir()) throw new IllegalArgumentException("Cel nie jest przedmiotem: " + materialName);
            c.material = material.name();
            c.dimension = section.getString("dimension", "OVERWORLD").toUpperCase(Locale.ROOT);
            if ("END".equals(c.dimension)) c.dimension = "THE_END";
            if (!Set.of("OVERWORLD", "NETHER", "THE_END").contains(c.dimension))
                throw new IllegalArgumentException("Nieznany wymiar: " + c.dimension);
            c.amount = Math.max(1, section.getInt("amount", 1));
            c.stars = Math.max(0, section.getInt("reward-stars", 0));
            c.xp = Math.max(0, section.getInt("reward-xp", 0));
            return c;
        } catch (Exception ex) {
            plugin.getLogger().warning("Nieprawidlowy kontrakt NPC '" + id + "': " + ex.getMessage());
            return null;
        }
    }

    private List<Contract> getContracts(Player player) {
        if (!schemaReady) return new ArrayList<>();
        String day = today();
        UUID uuid = player.getUniqueId();
        Map<Integer, Contract> assigned = new TreeMap<>();
        Set<Integer> occupiedSlots = new HashSet<>();
        Set<String> assignedIds = new HashSet<>();
        Set<String> assignedMaterials = new HashSet<>();
        try (PreparedStatement query = db.prepareStatement(
                "SELECT slot,quest_id,claimed FROM npc_contracts WHERE uuid=? AND day=? ORDER BY slot")) {
            query.setString(1, uuid.toString());
            query.setString(2, day);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    int slot = rows.getInt(1);
                    String id = rows.getString(2);
                    occupiedSlots.add(slot);
                    assignedIds.add(id);
                    Contract contract = readContract(id);
                    if (contract != null) assignedMaterials.add(contract.material);
                    if (contract != null && plugin.isDimensionEnabled(contract.dimension)) {
                        contract.slot = slot;
                        contract.day = day;
                        contract.claimed = rows.getInt(3) == 1;
                        assigned.put(slot, contract);
                    }
                }
            }
        } catch (SQLException ex) {
            plugin.getLogger().warning("Błąd odczytu kontraktów NPC: " + ex.getMessage());
            return new ArrayList<>();
        }

        // Disabled or temporarily missing definitions keep their daily slot and claimed state.
        // Toggling a dimension must not create additional reward opportunities that day.
        if (occupiedSlots.containsAll(List.of(0, 1, 2))) return new ArrayList<>(assigned.values());
        ConfigurationSection pool = quests().getConfigurationSection("contracts");
        if (pool == null || pool.getKeys(false).isEmpty()) return new ArrayList<>(assigned.values());

        Set<String> recentlyAssigned = new HashSet<>();
        try (PreparedStatement history = db.prepareStatement(
                "SELECT DISTINCT quest_id FROM npc_contract_history WHERE uuid=? AND day>=date(?, '-7 days')")) {
            history.setString(1, uuid.toString());
            history.setString(2, day);
            try (ResultSet rows = history.executeQuery()) {
                while (rows.next()) recentlyAssigned.add(rows.getString(1));
            }
        } catch (SQLException ex) {
            plugin.getLogger().warning("Nie udało się odczytać historii kontraktów: " + ex.getMessage());
            return new ArrayList<>(assigned.values());
        }
        Set<String> recentMaterials = contractMaterials(recentlyAssigned);

        List<String> candidates = new ArrayList<>(pool.getKeys(false));
        candidates.removeIf(id -> {
            Contract contract = readContract(id);
            return contract == null || !plugin.isDimensionEnabled(contract.dimension)
                    || assignedIds.contains(id) || recentlyAssigned.contains(id)
                    || assignedMaterials.contains(contract.material) || recentMaterials.contains(contract.material);
        });
        Collections.shuffle(candidates);

        for (int slot = 0; slot < 3; slot++) {
            if (occupiedSlots.contains(slot) || candidates.isEmpty()) continue;
            prioritizeContracts(candidates, assigned.values(), uuid, slot);
            if (candidates.isEmpty()) break;
            String id = candidates.remove(0);
            try (PreparedStatement insert = db.prepareStatement(
                    "INSERT OR IGNORE INTO npc_contracts(uuid,day,slot,quest_id,claimed) VALUES(?,?,?, ?,0)")) {
                insert.setString(1, uuid.toString());
                insert.setString(2, day);
                insert.setInt(3, slot);
                insert.setString(4, id);
                if (insert.executeUpdate() == 1) {
                    Contract contract = readContract(id);
                    if (contract != null) {
                        contract.slot = slot;
                        contract.day = day;
                        assigned.put(slot, contract);
                        candidates.removeIf(candidateId -> {
                            Contract candidate = readContract(candidateId);
                            return candidate == null || candidate.material.equals(contract.material);
                        });
                    }
                }
            } catch (SQLException ex) {
                plugin.getLogger().warning("Błąd przydzielania kontraktu NPC: " + ex.getMessage());
            }
        }
        return new ArrayList<>(assigned.values());
    }

    private Set<String> contractMaterials(Collection<String> ids) {
        Set<String> materials = new HashSet<>();
        for (String id : ids) {
            Contract contract = readContract(id);
            if (contract != null) materials.add(contract.material);
        }
        return materials;
    }

    private int contractTier(Contract c) {
        return c.xp >= 500 ? 2 : c.xp >= 250 ? 1 : 0;
    }

    private String contractCategory(Contract c) {
        String m = c.material;
        if (m.matches(".*(LOG|STEM|PLANKS|SAPLING|FENCE|TRAPDOOR|BAMBOO|LADDER|BARREL|SCAFFOLDING).*")) return "wood";
        if (m.matches(".*(STONE|BRICK|SAND|GRAVEL|CONCRETE|TERRACOTTA|GLASS|TUFF|DEEPSLATE|GRANITE|DIORITE|ANDESITE|ICE|MUD|PURPUR).*")) return "building";
        if (m.matches(".*(COOKED|BREAD|CAKE|COOKIE|PIE|STEW|SOUP|CARROT|POTATO|APPLE|BERRIES|WHEAT|BEETROOT|MELON|PUMPKIN|COD|SALMON|EGG).*")) return "food";
        if (m.matches(".*(RAIL|PISTON|REDSTONE|COMPARATOR|REPEATER|HOPPER|DISPENSER|DROPPER|OBSERVER|CRAFTER|MINECART|TARGET|NOTE_BLOCK).*")) return "mechanics";
        if (m.matches(".*(FLOWER|ORCHID|POPPY|DANDELION|ALLIUM|LILAC|ROSE|PEONY|CACTUS|VINE|DRIPLEAF|LILY|FUNGUS|WART|AZALEA|PROPAGULE).*")) return "plants";
        if (m.matches(".*(INGOT|DIAMOND|EMERALD|COAL|LAPIS|AMETHYST|QUARTZ|DEBRIS|COPPER|GOLD|IRON).*")) return "minerals";
        return "other";
    }

    private void prioritizeContracts(List<String> candidates, Collection<Contract> assigned, UUID uuid, int slot) {
        Map<String, String> last = new HashMap<>();
        try (PreparedStatement query = db.prepareStatement("SELECT quest_id, MAX(day) FROM npc_contract_history WHERE uuid=? GROUP BY quest_id")) {
            query.setString(1, uuid.toString());
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) last.put(rows.getString(1), rows.getString(2));
            }
        } catch (SQLException ex) {
            plugin.getLogger().warning("Nie udalo sie odczytac kolejnosci kontraktow: " + ex.getMessage());
        }
        Set<String> categories = new HashSet<>();
        for (Contract c : assigned) if (c.slot != slot) categories.add(contractCategory(c));
        Map<String, Contract> details = new HashMap<>();
        for (String id : candidates) details.put(id, readContract(id));
        candidates.removeIf(id -> details.get(id) == null || !plugin.isDimensionEnabled(details.get(id).dimension));
        Collections.shuffle(candidates);
        candidates.sort(Comparator.comparingInt((String id) -> Math.abs(contractTier(details.get(id)) - slot))
                .thenComparingInt(id -> categories.contains(contractCategory(details.get(id))) ? 1 : 0)
                .thenComparing(id -> last.getOrDefault(id, "")));
    }

    private Contract contractAt(List<Contract> contracts, int slot) {
        return contracts.stream().filter(contract -> contract.slot == slot).findFirst().orElse(null);
    }

    void spawnAt(Location location, CommandSenderAdapter reply) {
        if (location.getWorld() == null) return;
        YamlConfiguration yaml = NpcStateFiles.load(npcFile, plugin.getLogger());
        if (yaml == null || !loadSavedNpcChunk(yaml)) {
            reply.send(ChatColor.RED + "Nie można odczytać poprzedniego położenia Michaiła. Poprzedni NPC został zachowany.");
            return;
        }
        String npcName = yaml.getString("name", "Michaił Łomonosow");
        Villager villager = (Villager) location.getWorld().spawnEntity(location, EntityType.VILLAGER);
        if (!villager.isValid()) {
            reply.send(ChatColor.RED + "Postawienie Michaiła zostało anulowane. Poprzedni NPC został zachowany.");
            return;
        }
        configure(villager, npcName);
        yaml.set("world", location.getWorld().getName());
        yaml.set("x", location.getX());
        yaml.set("y", location.getY());
        yaml.set("z", location.getZ());
        yaml.set("yaw", location.getYaw());
        yaml.set("pitch", location.getPitch());
        yaml.set("uuid", villager.getUniqueId().toString());
        yaml.set("name", npcName);
        if (!saveNpc(yaml)) {
            villager.remove();
            reply.send(ChatColor.RED + "Nie udało się zapisać ustawień Michaiła. Poprzedni NPC został zachowany.");
            return;
        }
        removeOtherNpcs(villager.getUniqueId());
        playersInNpcRange.clear();
        reply.send(ChatColor.GREEN + "Michaił Łomonosow zajął już swoje miejsce.");
    }

    private void configure(Villager villager, String name) {
        if (villager.isInsideVehicle()) villager.leaveVehicle();
        villager.setAI(false);
        villager.setInvulnerable(true);
        villager.setSilent(false);
        villager.setPersistent(true);
        villager.setRemoveWhenFarAway(false);
        villager.setCollidable(false);
        villager.setCanPickupItems(false);
        villager.setProfession(Villager.Profession.CARTOGRAPHER);
        villager.setCustomName(ChatColor.GOLD + "✦ " + color(name) + ChatColor.GOLD + " ✦");
        villager.setCustomNameVisible(true);
        villager.getPersistentDataContainer().set(npcKey, PersistentDataType.BYTE, (byte) 1);
    }

    /**
     * Michaił pozostaje dokładnie w miejscu, obraca się ku graczom
     * i od czasu do czasu zagaduje każdego w promieniu pięciu bloków.
     */
    private void startAmbientTask() {
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!npcFile.exists()) return;
            YamlConfiguration yaml = NpcStateFiles.load(npcFile, plugin.getLogger());
            if (yaml == null) return;
            String savedUuid = yaml.getString("uuid", "");
            if (savedUuid.isBlank()) return;

            Entity entity;
            try {
                entity = Bukkit.getEntity(UUID.fromString(savedUuid));
            } catch (IllegalArgumentException ex) {
                return;
            }
            if (!(entity instanceof Villager villager) || !villager.isValid()) return;

            World savedWorld = Bukkit.getWorld(yaml.getString("world", ""));
            if (savedWorld == null || villager.getWorld() != savedWorld) return;

            Location anchor = new Location(savedWorld, yaml.getDouble("x"), yaml.getDouble("y"),
                    yaml.getDouble("z"), (float) yaml.getDouble("yaw"), 0.0f);

            // AI jest wyłączone, a dodatkowo kasujemy pęd i cofamy każde przesunięcie.
            villager.setAI(false);
            villager.setVelocity(new Vector(0, 0, 0));
            if (villager.getLocation().distanceSquared(anchor) > 0.0025) {
                villager.teleport(anchor);
            }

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
                    float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
                    villager.setRotation(yaw, 0.0f);
                }
            }

            // Dialog uruchamia się przy każdym ponownym wejściu w promień 5 bloków.
            // Gdy gracz wyjdzie poza zasięg, usuwamy go ze zbioru; kolejne podejście
            // wywoła następną, losową kwestię. Bez jednorazowego cooldownu.
            Set<UUID> nearbyNow = new HashSet<>();
            for (Player player : savedWorld.getPlayers()) {
                UUID playerId = player.getUniqueId();
                if (player.getLocation().distanceSquared(villager.getLocation()) > 25.0) continue;

                nearbyNow.add(playerId);
                if (playersInNpcRange.add(playerId)) {
                    long now = System.currentTimeMillis();
                    if (now - lastAmbientMessage.getOrDefault(playerId, 0L) >= AMBIENT_COOLDOWN_MS) {
                        lastAmbientMessage.put(playerId, now);
                        String line = AMBIENT_LINES[random.nextInt(AMBIENT_LINES.length)];
                        say(player, line);
                        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.55f, 1.35f);
                    }
                }
            }
            playersInNpcRange.retainAll(nearbyNow);
        }, 20L, 10L);
    }

    void renameNpc(String name, java.util.function.Consumer<String> reply) {
        if (!npcFile.exists()) { reply.accept(ChatColor.RED + "Michaił nie został jeszcze postawiony."); return; }
        YamlConfiguration yaml = NpcStateFiles.load(npcFile, plugin.getLogger());
        if (yaml == null) { reply.accept(ChatColor.RED + "Nie można odczytać ustawień Michaiła."); return; }
        Entity entity = findNpc(yaml);
        if (!(entity instanceof Villager villager) || !villager.isValid()) {
            reply.accept(ChatColor.RED + "Nie znaleziono Michaiła. Spróbuj ponownie po jego odtworzeniu."); return;
        }
        yaml.set("name", name);
        if (!saveNpc(yaml)) { reply.accept(ChatColor.RED + "Nie udało się zapisać nowej nazwy Michaiła."); return; }
        villager.setCustomName(ChatColor.GOLD + "✦ " + color(name) + ChatColor.GOLD + " ✦");
        villager.setCustomNameVisible(true);
        reply.accept(ChatColor.GREEN + "Zmieniono nazwę NPC na: " + color(name));
    }

    boolean removeNpc() {
        YamlConfiguration yaml = NpcStateFiles.load(npcFile, plugin.getLogger());
        if (yaml == null || !loadSavedNpcChunk(yaml)) return false;
        if (npcFile.exists() && !npcFile.delete()) {
            plugin.getLogger().warning("Nie można usunąć " + npcFile.getName());
            return false;
        }
        removeOtherNpcs(null);
        playersInNpcRange.clear();
        return true;
    }

    private void removeOtherNpcs(UUID keep) {
        for (World world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntities()) {
                if (!entity.getUniqueId().equals(keep) && entity.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) entity.remove();
            }
        }
    }

    private Entity findNpc(YamlConfiguration yaml) {
        if (!loadSavedNpcChunk(yaml)) return null;
        try {
            String id = yaml.getString("uuid", "");
            Entity entity = id.isBlank() ? null : Bukkit.getEntity(UUID.fromString(id));
            return entity instanceof Villager && entity.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)
                    ? entity : null;
        } catch (IllegalArgumentException ex) { return null; }
    }

    private boolean loadSavedNpcChunk(YamlConfiguration yaml) {
        if (!npcFile.exists()) return true;
        World world = Bukkit.getWorld(yaml.getString("world", ""));
        if (world == null || !yaml.contains("x") || !yaml.contains("y") || !yaml.contains("z")) return false;
        return world.getChunkAt((int) Math.floor(yaml.getDouble("x")) >> 4,
                (int) Math.floor(yaml.getDouble("z")) >> 4).load();
    }

    void teleportToNpc(Player player) {
        YamlConfiguration yaml = NpcStateFiles.load(npcFile, plugin.getLogger());
        if (yaml == null) { player.sendMessage(ChatColor.RED + "Nie można odczytać ustawień Michaiła."); return; }
        String worldName = yaml.getString("world");
        World world = worldName == null ? null : Bukkit.getWorld(worldName);
        if (world == null || !yaml.contains("x")) {
            player.sendMessage(ChatColor.RED + "NPC nie jest jeszcze postawiony.");
            return;
        }
        Location loc = new Location(world, yaml.getDouble("x"), yaml.getDouble("y"), yaml.getDouble("z"),
                (float) yaml.getDouble("yaw"), (float) yaml.getDouble("pitch"));
        world.getChunkAt(loc).load();
        player.teleport(loc);
    }

    @EventHandler public void onQuit(org.bukkit.event.player.PlayerQuitEvent event) {
        playersInNpcRange.remove(event.getPlayer().getUniqueId());
        lastAmbientMessage.remove(event.getPlayer().getUniqueId());
        lastWarning.remove(event.getPlayer().getUniqueId());
    }

    private boolean saveNpc(YamlConfiguration yaml) {
        return NpcStateFiles.save(yaml, npcFile, plugin.getLogger());
    }

    @EventHandler public void onNpcInteract(PlayerInteractEntityEvent event) {
        Entity entity = event.getRightClicked();
        if (!entity.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) return;
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND) return;
        Player player = event.getPlayer();
        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_TRADE, 0.8f, 0.9f);
        List<Contract> contracts = getContracts(player);
        if (contracts.isEmpty()) { say(player, "Na dziś nie mam wolnych zleceń. Zajrzyj jutro."); return; }
        say(player, "Mam dla ciebie trzy kontrakty. Wybierz te, które najbardziej ci odpowiadają.");
        open(player, contracts);
    }
    private void say(Player player, String message) {
        player.sendMessage(ChatColor.GOLD + "Michaił Łomonosow" + ChatColor.DARK_GRAY + " » "
                + ChatColor.YELLOW + message);
    }

    private void open(Player player, List<Contract> contracts) {
        String day = contracts.isEmpty() ? today() : contracts.get(0).day;
        ContractMenu menu = new ContractMenu(player.getUniqueId(), day, contracts);
        Inventory inventory = Bukkit.createInventory(menu, 54, TITLE);
        menu.inventory = inventory;
        ItemStack dark = item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        ItemStack green = item(Material.GREEN_STAINED_GLASS_PANE, " ", List.of());
        for (int slot = 0; slot < 54; slot++) inventory.setItem(slot, dark);
        for (int slot = 0; slot < 9; slot++) { inventory.setItem(slot, green); inventory.setItem(45 + slot, green); }
        for (int row = 1; row < 5; row++) { inventory.setItem(row * 9, green); inventory.setItem(row * 9 + 8, green); }
        inventory.setItem(4, item(Material.WRITABLE_BOOK, ChatColor.GOLD + "✦ KSIĘGA KONTRAKTÓW ✦",
                List.of(ChatColor.GRAY + "Michaił przygotował trzy zlecenia.",
                        ChatColor.GRAY + "Każde rozliczasz i odbierasz osobno.",
                        "", ChatColor.DARK_GREEN + "MISTRZ ZLECEŃ", ChatColor.DARK_GRAY + "3 kontrakty dziennie.")));
        int[] infoSlots = {20, 22, 24}, deliverSlots = {29, 31, 33}, rerollSlots = {38, 40, 42};
        for (int index = 0; index < 3; index++) {
            Contract c = contractAt(contracts, index);
            if (c == null) {
                inventory.setItem(infoSlots[index], item(Material.GRAY_DYE, ChatColor.GRAY + "KONTRAKT NIEDOSTĘPNY",
                        List.of(ChatColor.GRAY + "Brak dostępnego zlecenia w tym slocie.",
                                ChatColor.DARK_GRAY + "Wyłączony wymiar zachowuje przydział.")));
                continue;
            }
            Material required = Material.matchMaterial(c.material);
            if (required == null) required = Material.PAPER;
            int owned = count(player, required);
            List<String> lore = new ArrayList<>(wrapLore(c.description, 34));
            lore.add(""); lore.add(ChatColor.GRAY + "Wymagane: " + ChatColor.WHITE + c.amount + " × " + pretty(required));
            if (required.name().endsWith("SHULKER_BOX") || required.name().endsWith("BUNDLE"))
                lore.add(ChatColor.GRAY + "Przyjmuję wyłącznie puste pojemniki.");
            lore.add(ChatColor.GRAY + "Masz: " + (owned >= c.amount ? ChatColor.GREEN : ChatColor.RED) + Math.min(owned, c.amount) + ChatColor.GRAY + " / " + c.amount);
            lore.add(""); lore.add(ChatColor.GOLD + "Nagroda: " + c.stars + " ★"); lore.add(ChatColor.GREEN + "+" + c.xp + " XP");
            lore.add(""); lore.add(c.claimed ? ChatColor.GREEN + "✔ Kontrakt rozliczony" : ChatColor.YELLOW + "Dostawa do rozliczenia");
            inventory.setItem(infoSlots[index], item(required, ChatColor.GOLD + String.valueOf(index + 1) + ". " + c.name, lore));
            if (c.claimed) {
                inventory.setItem(deliverSlots[index], item(Material.LIME_DYE, ChatColor.GREEN + "KONTRAKT ROZLICZONY", List.of(ChatColor.GRAY + "To zlecenie zostało już wykonane.")));
                inventory.setItem(rerollSlots[index], item(Material.GRAY_DYE, ChatColor.DARK_GRAY + "KONTRAKT ZAKOŃCZONY", List.of(ChatColor.GRAY + "Nie można go już zmienić.")));
            } else {
                inventory.setItem(deliverSlots[index], item(owned >= c.amount ? Material.LIME_CONCRETE : Material.GRAY_DYE,
                        owned >= c.amount ? ChatColor.GREEN + "ODDAJ TOWAR" : ChatColor.RED + "BRAKUJE TOWARU",
                        List.of(ChatColor.GRAY + "Wymagane: " + c.amount + " × " + pretty(required), ChatColor.GRAY + "W ekwipunku: " + owned, "",
                                owned >= c.amount ? ChatColor.YELLOW + "Kliknij, aby odebrać zapłatę." : ChatColor.DARK_GRAY + "Wróć po zebraniu całej dostawy.")));
                inventory.setItem(rerollSlots[index], item(Material.EXPERIENCE_BOTTLE, ChatColor.LIGHT_PURPLE + "PRZELOSUJ KONTRAKT",
                        List.of(ChatColor.GRAY + "Wylosuj inne zlecenie w tym miejscu.", "", ChatColor.YELLOW + "Koszt: 10 poziomów Minecraft")));
            }
        }
        inventory.setItem(49, item(Material.BARRIER, ChatColor.RED + "ZAMKNIJ KSIĘGĘ", List.of(ChatColor.GRAY + "Wróć, kiedy będziesz gotów.")));
        player.openInventory(inventory);
    }

    @EventHandler public void onContractClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof ContractMenu menu)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!menu.playerId.equals(player.getUniqueId())) return;
        switch (event.getClick()) {
            case LEFT, RIGHT, SHIFT_LEFT, SHIFT_RIGHT -> { }
            default -> { return; }
        }
        int clicked = event.getRawSlot();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.isOnline() && player.getOpenInventory().getTopInventory().getHolder() == menu)
                handleContractClick(player, menu, clicked);
        });
    }

    private void handleContractClick(Player player, ContractMenu menu, int clicked) {
        if (clicked == 49) { player.closeInventory(); return; }
        int slot = switch (clicked) { case 29, 38 -> 0; case 31, 40 -> 1; case 33, 42 -> 2; default -> -1; };
        if (slot < 0) return;
        if (player.getGameMode() != GameMode.SURVIVAL) { say(player, "Kontrakty rozliczamy w trybie przetrwania."); return; }
        if (!menu.day.equals(today())) {
            say(player, "Rozpoczął się nowy dzień. Sprawdź aktualne zlecenia.");
            open(player, getContracts(player));
            return;
        }
        String expectedId = menu.questIds.get(slot);
        if (expectedId == null) return;
        if (clicked == 29 || clicked == 31 || clicked == 33) deliverContract(player, slot, menu.day, expectedId);
        else rerollContract(player, slot, menu.day, expectedId);
    }

    private void deliverContract(Player player, int slot, String day, String expectedId) {
        List<Contract> contracts = getContracts(player);
        Contract c = contractAt(contracts, slot);
        if (c == null || c.claimed || !expectedId.equals(c.id) || !day.equals(c.day)) { open(player, contracts); return; }
        Material required = Material.matchMaterial(c.material);
        if (required == null) return;
        int have = count(player, required);
        if (have < c.amount) { player.sendMessage(ChatColor.YELLOW + "Brakuje ci jeszcze " + (c.amount - have) + " × " + pretty(required) + "."); open(player, contracts); return; }
        ItemStack[] original = cloneContents(player.getInventory().getStorageContents());
        ItemStack[] remaining = removeDelivery(original, required, c.amount);
        if (remaining == null) return;
        int previousLevel = player.getLevel(), previousTotal = player.getTotalExperience();
        float previousExp = player.getExp();
        try {
            boolean completed = completeDelivery(db, player.getUniqueId(), day, slot, expectedId, c.stars,
                    () -> {
                        player.getInventory().setStorageContents(remaining);
                        if (c.xp > 0) player.giveExp(c.xp);
                    },
                    () -> {
                        try { player.getInventory().setStorageContents(original); }
                        finally { restoreExperience(player, previousLevel, previousExp, previousTotal); }
                    });
            if (!completed) {
                player.sendMessage(ChatColor.RED + "Kontrakt został już zmieniony lub rozliczony. Towar pozostał w ekwipunku.");
                open(player, getContracts(player));
                return;
            }
        } catch (SQLException | RuntimeException ex) {
            plugin.getLogger().warning("Błąd zatwierdzania kontraktu NPC: " + ex.getMessage());
            player.sendMessage(ChatColor.RED + "Nie udało się rozliczyć kontraktu. Spróbuj ponownie.");
            return;
        }
        if (c.stars > 0) {
            player.sendMessage(ChatColor.GOLD + "★ " + ChatColor.YELLOW + "+" + c.stars
                    + " gwiazdek! " + ChatColor.GRAY + "Saldo: " + ChatColor.WHITE + crates.getStars(player.getUniqueId()) + " ★");
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.4f);
        }
        say(player, "Dostawa się zgadza. Dobra robota — oto twoja zapłata.");
        open(player, getContracts(player));
    }

    /** SQL reward and claim are committed together; inventory and XP callbacks are restored on failure. */
    static boolean completeDelivery(Connection connection, UUID uuid, String day, int slot, String expectedId,
                                    int stars, Runnable removeItems, Runnable restoreItems) throws SQLException {
        if (!connection.getAutoCommit()) throw new SQLException("Kontrakt wymaga własnej transakcji rozliczenia");
        connection.setAutoCommit(false);
        boolean inventoryChanged = false;
        boolean transactionFinished = false;
        Throwable failure = null;
        try {
            try (PreparedStatement update = connection.prepareStatement(
                    "UPDATE npc_contracts SET claimed=1 WHERE uuid=? AND day=? AND slot=? AND quest_id=? AND claimed=0")) {
                update.setString(1, uuid.toString());
                update.setString(2, day);
                update.setInt(3, slot);
                update.setString(4, expectedId);
                if (update.executeUpdate() != 1) { connection.rollback(); transactionFinished = true; return false; }
            }
            if (stars > 0) {
                try (PreparedStatement reward = connection.prepareStatement(
                        "INSERT INTO dq_wallet(uuid,stars) VALUES(?,?) ON CONFLICT(uuid) DO UPDATE SET stars=MIN(2147483647, stars+excluded.stars)")) {
                    reward.setString(1, uuid.toString());
                    reward.setInt(2, stars);
                    reward.executeUpdate();
                }
            }
            inventoryChanged = true;
            removeItems.run();
            connection.commit();
            transactionFinished = true;
            return true;
        } catch (SQLException | RuntimeException ex) {
            failure = ex;
            try { connection.rollback(); transactionFinished = true; }
            catch (SQLException rollbackFailure) {
                ex.addSuppressed(rollbackFailure);
                java.util.logging.Logger.getLogger("DailyQuests").severe(
                        "Nie cofnięto kontraktu Michaiła; połączenie pozostaje zablokowane: " + rollbackFailure.getMessage());
            }
            if (inventoryChanged) {
                try { restoreItems.run(); } catch (RuntimeException restoreFailure) { ex.addSuppressed(restoreFailure); }
            }
            throw ex;
        } finally {
            try { if (transactionFinished) connection.setAutoCommit(true); }
            catch (SQLException restoreModeFailure) {
                if (failure != null) failure.addSuppressed(restoreModeFailure);
                java.util.logging.Logger.getLogger("DailyQuests").severe(
                        "Nie udało się przywrócić połączenia po kontrakcie Michaiła: " + restoreModeFailure.getMessage());
            }
        }
    }

    private void rerollContract(Player player, int slot, String day, String expectedId) {
        List<Contract> currentContracts = getContracts(player);
        Contract current = contractAt(currentContracts, slot);
        if (current == null || current.claimed || !expectedId.equals(current.id) || !day.equals(current.day)) { say(player, "Tego kontraktu nie można już zmienić."); open(player, currentContracts); return; }
        ConfigurationSection pool = quests().getConfigurationSection("contracts"); if (pool == null) return;
        Set<String> used = new HashSet<>(); for (Contract c : currentContracts) if (c.slot != slot) used.add(c.id);
        Set<String> recent = new HashSet<>();
        try (PreparedStatement history = db.prepareStatement("SELECT DISTINCT quest_id FROM npc_contract_history WHERE uuid=? AND day>=date(?, '-7 days')")) {
            history.setString(1, player.getUniqueId().toString()); history.setString(2, day);
            try (ResultSet rows = history.executeQuery()) { while (rows.next()) recent.add(rows.getString(1)); }
        } catch (SQLException ex) { plugin.getLogger().warning("Błąd odczytu historii kontraktów: " + ex.getMessage()); say(player, "Historia zleceń jest chwilowo niedostępna."); return; }
        recent.add(current.id);
        recent.addAll(used);
        Set<String> recentMaterials = contractMaterials(recent);
        List<String> candidates = new ArrayList<>(pool.getKeys(false));
        candidates.removeIf(id -> { Contract c = readContract(id); return c == null || !plugin.isDimensionEnabled(c.dimension) || used.contains(id) || id.equals(current.id) || recent.contains(id) || recentMaterials.contains(c.material); });
        if (candidates.isEmpty()) { say(player, "Nie mam teraz innego zlecenia."); open(player, currentContracts); return; }
        if (player.getLevel() < 10) { say(player, "Do ponownego losowania potrzebujesz 10 poziomów doświadczenia."); open(player, currentContracts); return; }
        prioritizeContracts(candidates, currentContracts, player.getUniqueId(), slot);
        if (candidates.isEmpty()) { say(player, "Pula zleceń została zmieniona. Spróbuj ponownie."); return; }
        int previousLevel = player.getLevel(), previousTotal = player.getTotalExperience();
        float previousExp = player.getExp();
        try {
            boolean changed = completeReroll(db, player.getUniqueId(), day, slot, expectedId, candidates.get(0),
                    () -> player.setLevel(previousLevel - 10),
                    () -> restoreExperience(player, previousLevel, previousExp, previousTotal));
            if (!changed) { say(player, "Nie udało się zmienić kontraktu."); open(player, getContracts(player)); return; }
        } catch (SQLException | RuntimeException ex) {
            plugin.getLogger().warning("Nie udało się przerzucić kontraktu NPC: " + ex.getMessage());
            say(player, "Coś poszło nie tak. Spróbuj ponownie.");
            open(player, getContracts(player));
            return;
        }
        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.9f, 1.2f);
        say(player, "Mam dla ciebie coś innego. Nowy kontrakt kosztował 10 poziomów doświadczenia.");
        open(player, getContracts(player));
    }

    static boolean completeReroll(Connection connection, UUID uuid, String day, int slot, String expectedId,
                                  String replacement, Runnable chargeLevels, Runnable restoreLevels) throws SQLException {
        return WorldRewardTransaction.complete(connection, () -> {
            try (PreparedStatement update = connection.prepareStatement(
                    "UPDATE npc_contracts SET quest_id=?,claimed=0 WHERE uuid=? AND day=? AND slot=? AND quest_id=? AND claimed=0")) {
                update.setString(1, replacement);
                update.setString(2, uuid.toString());
                update.setString(3, day);
                update.setInt(4, slot);
                update.setString(5, expectedId);
                return update.executeUpdate() == 1;
            }
        }, chargeLevels, restoreLevels);
    }

    private static void restoreExperience(Player player, int level, float exp, int total) {
        player.setLevel(level);
        player.setExp(exp);
        player.setTotalExperience(total);
    }
    @EventHandler public void onContractDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ContractMenu) event.setCancelled(true);
    }

    @EventHandler public void onNpcMount(EntityMountEvent event) {
        if (!event.getEntity().getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)
                && !event.getMount().getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) return;
        event.setCancelled(true);
        if (event.getEntity().isInsideVehicle()) event.getEntity().leaveVehicle();
    }

    @EventHandler public void onNpcDamage(EntityDamageEvent event) {
        if (!event.getEntity().getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) return;
        event.setCancelled(true);
        if (event instanceof EntityDamageByEntityEvent hit && hit.getDamager() instanceof Player player) {
            long now=System.currentTimeMillis();
            if(now-lastWarning.getOrDefault(player.getUniqueId(),0L)>=2500L) {
                lastWarning.put(player.getUniqueId(),now);
                String[] lines={"Ejże, młodzieńcze! Rąk na starszych się nie podnosi. Okaż nieco szacunku.","Spokojnie, mój drogi. Mądrości nie wykuwa się pięścią.","Za moich czasów uczono, że starszyzna zasługuje na szacunek.","Ho, ho! Jeśli masz tyle energii, spożytkuj ją na porządne zadanie, nie na mnie."};
                say(player,lines[random.nextInt(lines.length)]);
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.65f, 0.85f);
            }
        }
    }

    private int count(Player player, Material material) {
        long count = 0;
        for (ItemStack stack : player.getInventory().getStorageContents())
            if (isDeliverable(stack, material)) count += stack.getAmount();
        return (int) Math.min(Integer.MAX_VALUE, count);
    }

    static boolean isDeliverable(ItemStack stack, Material material) {
        if (stack == null || stack.getType() != material || stack.getAmount() <= 0) return false;
        ItemMeta meta = stack.getItemMeta();
        if (meta instanceof BlockStateMeta blockStateMeta
                && blockStateMeta.getBlockState() instanceof Container container
                && !container.getInventory().isEmpty()) return false;
        return !(meta instanceof BundleMeta bundle && bundle.hasItems());
    }

    static ItemStack[] cloneContents(ItemStack[] contents) {
        ItemStack[] copy = new ItemStack[contents.length];
        for (int slot = 0; slot < contents.length; slot++) {
            if (contents[slot] != null) copy[slot] = contents[slot].clone();
        }
        return copy;
    }

    static ItemStack[] removeDelivery(ItemStack[] contents, Material material, int amount) {
        ItemStack[] remaining = cloneContents(contents);
        int left = amount;
        for (int slot = 0; slot < remaining.length && left > 0; slot++) {
            ItemStack stack = remaining[slot];
            if (!isDeliverable(stack, material)) continue;
            int take = Math.min(left, stack.getAmount());
            if (take == stack.getAmount()) remaining[slot] = null;
            else stack.setAmount(stack.getAmount() - take);
            left -= take;
        }
        return left == 0 ? remaining : null;
    }

    /**
     * Minecraft nie zawija automatycznie długich linii lore w tooltipach.
     * Dzielimy opis na krótkie linie, aby podpowiedź nie rozciągała się przez ekran.
     */
    private List<String> wrapLore(String text, int maxLength) {
        String plain = ChatColor.stripColor(text == null ? "" : text).trim();
        List<String> lines = new ArrayList<>();
        if (plain.isEmpty()) return lines;

        StringBuilder line = new StringBuilder();
        for (String word : plain.split("\\s+")) {
            if (line.length() > 0 && line.length() + 1 + word.length() > maxLength) {
                lines.add(ChatColor.GRAY + line.toString());
                line.setLength(0);
            }
            if (line.length() > 0) line.append(' ');
            line.append(word);
        }
        if (line.length() > 0) lines.add(ChatColor.GRAY + line.toString());
        return lines;
    }

    private ItemStack item(Material material, String name, List<String> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        meta.setDisplayName(name);
        meta.setLore(lore);
        stack.setItemMeta(meta);
        return stack;
    }

    private String color(String value) {
        return ChatColor.translateAlternateColorCodes('&', value == null ? "" : value);
    }

    private String pretty(Material material) {
        StringJoiner out = new StringJoiner(" ");
        for (String part : material.name().toLowerCase(Locale.ROOT).split("_"))
            out.add(Character.toUpperCase(part.charAt(0)) + part.substring(1));
        return out.toString();
    }

    interface CommandSenderAdapter { void send(String message); }
}
