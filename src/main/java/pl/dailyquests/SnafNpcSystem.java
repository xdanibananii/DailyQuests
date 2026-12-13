package pl.dailyquests;

import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.NamespacedKey;
import org.bukkit.util.Vector;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.inventory.meta.SuspiciousStewMeta;

import java.io.File;
import java.sql.*;
import java.util.*;

public final class SnafNpcSystem implements Listener {
    private static final String TITLE = ChatColor.DARK_GREEN + "SNAF — ZUPA NA DZIEŃ";
    private final DailyQuestsPlugin plugin;
    private final Connection db;
    private final NamespacedKey npcKey;
    private final File npcFile;
    private final Random random = new Random();

    static final class SoupHolder implements InventoryHolder {
        final UUID owner;
        private Inventory inventory;
        SoupHolder(UUID owner) { this.owner = owner; }
        @Override public Inventory getInventory() { return inventory; }
    }

    private final Set<UUID> playersInNpcRange = new HashSet<>();
    private final Map<UUID, Long> lastAmbientMessage = new HashMap<>();
    private final Map<UUID, Long> lastWarning = new HashMap<>();
    private static final long AMBIENT_COOLDOWN_MS = 20_000L;
    private static final String[] AMBIENT_LINES = {
            "Pssst! Czujesz ten zapach? Coś dobrego właśnie się gotuje.",
            "Podejdź bliżej, wędrowcze. Zupa najlepiej smakuje po ciężkiej pracy.",
            "Nie oceniaj potrawki po wyglądzie... czasem jest podejrzanie dobra.",
            "Każdy bohater potrzebuje ciepłego posiłku.",
            "Garnek nigdy nie kłamie. No, prawie nigdy.",
            "Wróć jutro, może wymyślę coś jeszcze smaczniejszego."
    };
    private static final String[] WARNING_LINES = {
            "Ej! Uważaj, bo rozlejesz cały garnek!",
            "Nie bij kucharza, bo zostaniesz bez obiadu!",
            "Spokojnie! Tą chochlą potrafię się bronić!",
            "Zamiast mnie szturchać, lepiej spróbuj dzisiejszej zupy."
    };

    private static final String[] GREETINGS = {
            "Oho! Gość! Właśnie dochodzi świeża zupka.",
            "Witaj, głodomorze! Trzy porcje dziennie — taka jest moja zasada.",
            "Dziś polecam grzybową. Chociaż czasem trafi się coś... podejrzanego.",
            "Nie stój tak, podejdź bliżej! Mam dla ciebie coś ciepłego.",
            "Pamiętaj: kto je zupę, ten ma siłę na kolejne przygody!"
    };

    SnafNpcSystem(DailyQuestsPlugin plugin) {
        this.plugin = plugin;
        this.db = plugin.database();
        this.npcKey = new NamespacedKey(plugin, "snaf_npc");
        this.npcFile = new File(plugin.getDataFolder(), "snaf_npc.yml");
        try (Statement statement = db.createStatement()) {
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS snaf_daily_claims (uuid TEXT NOT NULL, day TEXT NOT NULL, claimed_at INTEGER NOT NULL, PRIMARY KEY(uuid,day))");
        } catch (SQLException ex) {
            plugin.getLogger().severe("Nie można utworzyć tabeli dziennych odbiorów Snafa: " + ex.getMessage());
        }
        restoreNpc();
        startAmbientTask();
    }

    private String today() {
        return plugin.questDay();
    }

    private void restoreNpc() {
        if (!npcFile.exists()) return;
        YamlConfiguration yaml = readNpc();
        if (yaml == null) return;
        World world = Bukkit.getWorld(yaml.getString("world", ""));
        if (world == null || !yaml.contains("x")) return;
        Location location = new Location(world, yaml.getDouble("x"), yaml.getDouble("y"), yaml.getDouble("z"),
                (float) yaml.getDouble("yaw"), (float) yaml.getDouble("pitch"));
        world.getChunkAt(location).load();
        String saved = yaml.getString("uuid", "");
        Entity existing = null;
        try { if (!saved.isBlank()) existing = Bukkit.getEntity(UUID.fromString(saved)); }
        catch (IllegalArgumentException ignored) { }
        if (existing instanceof Villager villager
                && villager.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) {
            configure(villager, yaml.getString("name", "Snaf"));
            return;
        }
        if (existing != null) {
            plugin.getLogger().warning("Zapisany UUID Snafa wskazuje inną encję; nie zmieniono jej.");
            return;
        }
        Villager villager = (Villager) world.spawnEntity(location, EntityType.VILLAGER);
        if (!villager.isValid()) {
            villager.remove();
            plugin.getLogger().warning("Odtworzenie Snafa zostało anulowane.");
            return;
        }
        configure(villager, yaml.getString("name", "Snaf"));
        yaml.set("uuid", villager.getUniqueId().toString());
        if (!save(yaml)) villager.remove();
    }

    void spawnAt(Location location, java.util.function.Consumer<String> reply) {
        if (location.getWorld() == null) return;
        YamlConfiguration yaml = readNpc();
        if (yaml == null || !loadSavedNpcChunk(yaml)) {
            reply.accept(ChatColor.RED + "Nie można odczytać poprzedniej lokalizacji Snafa. Sprawdź plik NPC i dostępność świata.");
            return;
        }
        Villager villager = (Villager) location.getWorld().spawnEntity(location, EntityType.VILLAGER);
        if (!villager.isValid()) {
            villager.remove();
            reply.accept(ChatColor.RED + "Postawienie Snafa zostało anulowane. Poprzedni NPC pozostaje bez zmian.");
            return;
        }
        String name = yaml.getString("name", "Snaf");
        configure(villager, name);
        yaml.set("world", location.getWorld().getName());
        yaml.set("x", location.getX()); yaml.set("y", location.getY()); yaml.set("z", location.getZ());
        yaml.set("yaw", location.getYaw()); yaml.set("pitch", location.getPitch());
        yaml.set("uuid", villager.getUniqueId().toString()); yaml.set("name", name);
        if (!save(yaml)) {
            villager.remove();
            reply.accept(ChatColor.RED + "Nie zapisano nowej lokalizacji Snafa. Poprzedni NPC pozostaje bez zmian.");
            return;
        }
        removeNpcEntitiesExcept(villager.getUniqueId());
        reply.accept(ChatColor.GREEN + "Postawiono Snafa.");
    }

    private void configure(Villager villager, String name) {
        if (villager.isInsideVehicle()) villager.leaveVehicle();
        villager.setAI(false); villager.setInvulnerable(true); villager.setPersistent(true);
        villager.setRemoveWhenFarAway(false); villager.setCanPickupItems(false); villager.setCollidable(false);
        villager.setProfession(Villager.Profession.FARMER);
        villager.setCustomName(ChatColor.GREEN + "✦ " + ChatColor.WHITE + color(name) + ChatColor.GREEN + " ✦");
        villager.setCustomNameVisible(true);
        villager.getPersistentDataContainer().set(npcKey, PersistentDataType.BYTE, (byte) 1);
    }

    boolean removeNpc() {
        YamlConfiguration yaml = readNpc();
        if (yaml == null || !loadSavedNpcChunk(yaml)) return false;
        try { java.nio.file.Files.deleteIfExists(npcFile.toPath()); }
        catch (java.io.IOException ex) {
            plugin.getLogger().warning("Nie usunięto pliku Snafa: " + ex.getMessage());
            return false;
        }
        removeNpcEntitiesExcept(null);
        return true;
    }

    private void removeNpcEntitiesExcept(UUID keep) {
        for (World world : Bukkit.getWorlds()) for (Entity entity : world.getEntities()) {
            if (entity instanceof Villager villager
                    && !villager.getUniqueId().equals(keep)
                    && villager.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) villager.remove();
        }
        playersInNpcRange.clear();
    }

    void renameNpc(String name, java.util.function.Consumer<String> reply) {
        if (!npcFile.exists()) { reply.accept(ChatColor.RED + "Snaf nie jest jeszcze postawiony."); return; }
        YamlConfiguration yaml = readNpc();
        if (yaml == null) { reply.accept(ChatColor.RED + "Nie można odczytać pliku Snafa."); return; }
        yaml.set("name", name);
        if (!save(yaml)) { reply.accept(ChatColor.RED + "Nie zapisano nowej nazwy Snafa."); return; }
        Entity entity = findNpc(yaml);
        if (entity instanceof Villager villager) configure(villager, name);
        reply.accept(ChatColor.GREEN + "Zmieniono nazwę Snafa na: " + color(name));
    }

    void teleport(Player player) {
        if (!npcFile.exists()) { player.sendMessage(ChatColor.RED + "Snaf nie jest jeszcze postawiony."); return; }
        YamlConfiguration yaml = readNpc();
        if (yaml == null) { player.sendMessage(ChatColor.RED + "Nie można odczytać pliku Snafa."); return; }
        Entity entity = findNpc(yaml);
        if (entity == null) { player.sendMessage(ChatColor.RED + "Nie znaleziono Snafa."); return; }
        if (!player.teleport(entity.getLocation())) player.sendMessage(ChatColor.RED + "Teleportacja do Snafa została anulowana.");
    }

    private Entity findNpc(YamlConfiguration yaml) {
        if (!loadSavedNpcChunk(yaml)) return null;
        try {
            String saved = yaml.getString("uuid", "");
            Entity entity = saved.isBlank() ? null : Bukkit.getEntity(UUID.fromString(saved));
            return entity instanceof Villager && entity.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)
                    ? entity : null;
        } catch (IllegalArgumentException ex) { return null; }
    }

    private boolean loadSavedNpcChunk(YamlConfiguration yaml) {
        if (!yaml.contains("world")) return !npcFile.exists();
        World world = Bukkit.getWorld(yaml.getString("world", ""));
        if (world == null || !yaml.contains("x") || !yaml.contains("y") || !yaml.contains("z")) return false;
        return world.getChunkAt((int) Math.floor(yaml.getDouble("x")) >> 4,
                (int) Math.floor(yaml.getDouble("z")) >> 4).load();
    }

    private YamlConfiguration readNpc() {
        return NpcStateFiles.load(npcFile, plugin.getLogger());
    }

    private boolean save(YamlConfiguration yaml) {
        return NpcStateFiles.save(yaml, npcFile, plugin.getLogger());
    }

    @EventHandler
    public void onNpcClick(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (!(event.getRightClicked() instanceof Villager villager)
                || !villager.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) return;
        event.setCancelled(true);
        Player player = event.getPlayer();
        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_TRADE, 0.8f, 1.15f);
        say(player, GREETINGS[random.nextInt(GREETINGS.length)]);
        open(player);
    }

    @EventHandler
    public void onMount(EntityMountEvent event) {
        boolean npcPassenger = event.getEntity().getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE);
        if (!npcPassenger && !event.getMount().getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) return;
        event.setCancelled(true);
        if (npcPassenger && event.getEntity().isInsideVehicle()) event.getEntity().leaveVehicle();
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
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.65f, 0.85f);
            }
        }
    }

    private void startAmbientTask() {
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!npcFile.exists()) return;
            YamlConfiguration yaml = readNpc();
            if (yaml == null) return;
            String savedUuid = yaml.getString("uuid", "");
            if (savedUuid.isBlank()) return;
            Entity entity;
            try { entity = Bukkit.getEntity(UUID.fromString(savedUuid)); }
            catch (IllegalArgumentException ex) { return; }
            if (!(entity instanceof Villager villager) || !villager.isValid()
                    || !villager.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) return;
            World savedWorld = Bukkit.getWorld(yaml.getString("world", ""));
            if (savedWorld == null) return;

            Location anchor = new Location(savedWorld, yaml.getDouble("x"), yaml.getDouble("y"),
                    yaml.getDouble("z"), (float) yaml.getDouble("yaw"), 0.0f);
            villager.setAI(false);
            villager.setVelocity(new Vector(0, 0, 0));
            if (villager.getWorld() != savedWorld || villager.getLocation().distanceSquared(anchor) > 0.0025) {
                if (!villager.teleport(anchor)) return;
            }

            Player nearest = null;
            double nearestDistance = Double.MAX_VALUE;
            for (Player player : savedWorld.getPlayers()) {
                double distance = player.getLocation().distanceSquared(villager.getLocation());
                if (distance < nearestDistance) { nearest = player; nearestDistance = distance; }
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
                        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.55f, 1.35f);
                    }
                }
            }
            playersInNpcRange.retainAll(nearbyNow);
        }, 20L, 10L);
    }

    @EventHandler
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        playersInNpcRange.remove(uuid);
        lastAmbientMessage.remove(uuid);
        lastWarning.remove(uuid);
    }

    private void say(Player player, String message) {
        player.sendMessage(ChatColor.GREEN + "Snaf" + ChatColor.DARK_GRAY + " » "
                + ChatColor.WHITE + message);
    }

    private boolean alreadyClaimed(UUID uuid) {
        try (PreparedStatement query = db.prepareStatement("SELECT 1 FROM snaf_daily_claims WHERE uuid=? AND day=?")) {
            query.setString(1, uuid.toString()); query.setString(2, today());
            try (ResultSet result = query.executeQuery()) { return result.next(); }
        } catch (SQLException ex) {
            plugin.getLogger().warning("Nie udało się sprawdzić odbioru Snafa: " + ex.getMessage());
            return true;
        }
    }

    private void open(Player player) {
        SoupHolder holder = new SoupHolder(player.getUniqueId());
        Inventory inventory = Bukkit.createInventory(holder, 27, TITLE);
        holder.inventory = inventory;
        ItemStack filler = item(Material.GREEN_STAINED_GLASS_PANE, " ", List.of());
        for (int slot = 0; slot < 27; slot++) if (slot < 9 || slot > 17) inventory.setItem(slot, filler);
        boolean claimed = alreadyClaimed(player.getUniqueId());
        inventory.setItem(13, item(claimed ? Material.BARRIER : Material.MUSHROOM_STEW,
                claimed ? ChatColor.RED + "Dzisiejsza porcja odebrana" : ChatColor.GREEN + "Odbierz 3 zupki",
                claimed ? List.of(ChatColor.GRAY + "Wróć jutro — Snaf znów coś ugotuje.")
                        : List.of(ChatColor.GRAY + "Dostaniesz łącznie 3 zupki.",
                        ChatColor.YELLOW + "Każda jest losowana osobno:",
                        ChatColor.WHITE + "80% — zupa grzybowa",
                        ChatColor.LIGHT_PURPLE + "20% — potrawka z losowym efektem",
                        ChatColor.DARK_GRAY + "Limit odnawia się o północy.")));
        inventory.setItem(22, item(Material.CLOCK, ChatColor.YELLOW + "Codzienny limit",
                List.of(ChatColor.GRAY + "3 sztuki na gracza, każdego dnia.")));
        player.openInventory(inventory);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof SoupHolder holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || event.getRawSlot() != 13) return;
        if (!holder.owner.equals(player.getUniqueId())) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.isOnline() && player.getOpenInventory().getTopInventory().getHolder() == holder) claim(player);
        });
    }

    private void claim(Player player) {
        if (player.getGameMode() != GameMode.SURVIVAL) {
            player.sendMessage(ChatColor.RED + "Zupę możesz odbierać w trybie Survival.");
            return;
        }
        String day = today();
        int soups = 0, stews = 0;
        List<ItemStack> portions = new ArrayList<>(3);
        try {
            // Construct every portion before claiming the day or changing the inventory.
            for (int i = 0; i < 3; i++) {
                if (random.nextDouble() < 0.20) {
                    portions.add(createEffectStew());
                    stews++;
                } else {
                    portions.add(new ItemStack(Material.MUSHROOM_STEW));
                    soups++;
                }
            }
            WorldRewardDelivery delivery = new WorldRewardDelivery(player);
            boolean claimed = WorldRewardTransaction.complete(db, () -> {
                try (PreparedStatement insert = db.prepareStatement(
                        "INSERT OR IGNORE INTO snaf_daily_claims(uuid,day,claimed_at) VALUES(?,?,?)")) {
                    insert.setString(1, player.getUniqueId().toString());
                    insert.setString(2, day);
                    insert.setLong(3, System.currentTimeMillis());
                    return insert.executeUpdate() == 1;
                }
            }, () -> portions.forEach(stack -> delivery.add(stack, true)), delivery::restore);
            if (!claimed) {
                player.sendMessage(ChatColor.RED + "Dzisiejsze 3 zupki zostały już odebrane. Wróć jutro!");
                open(player);
                return;
            }
        } catch (SQLException | RuntimeException ex) {
            plugin.getLogger().warning("Nie udało się wydać porcji Snafa: " + ex.getMessage());
            for (Throwable suppressed : ex.getSuppressed())
                plugin.getLogger().severe("Błąd odtwarzania porcji Snafa: " + suppressed.getMessage());
            player.sendMessage(ChatColor.RED + "Nie udało się odebrać zupy. Spróbuj ponownie później.");
            return;
        }
        player.sendMessage(ChatColor.GREEN + "Snaf wręcza ci dzisiejszą porcję: "
                + ChatColor.WHITE + soups + "× zupa grzybowa"
                + ChatColor.GRAY + " oraz " + ChatColor.LIGHT_PURPLE + stews + "× potrawka z losowym efektem"
                + ChatColor.GRAY + ".");
        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_YES, 0.8f, 1.2f);
        open(player);
    }

    private record StewEffect(String name, PotionEffectType type, int durationTicks) { }

    // Pula efektów Snafa; jej zawartość i czasy pozostają bez zmian.
    private static final List<StewEffect> STEW_EFFECTS = List.of(
            new StewEffect("Odporność na ogień", PotionEffectType.FIRE_RESISTANCE, 80),
            new StewEffect("Ślepota", PotionEffectType.BLINDNESS, 120),
            new StewEffect("Nasycenie", PotionEffectType.SATURATION, 7),
            new StewEffect("Podskok", PotionEffectType.JUMP_BOOST, 120),
            new StewEffect("Zatrucie", PotionEffectType.POISON, 240),
            new StewEffect("Regeneracja", PotionEffectType.REGENERATION, 160),
            new StewEffect("Osłabienie", PotionEffectType.WEAKNESS, 180),
            new StewEffect("Wither", PotionEffectType.WITHER, 160)
    );

    private ItemStack createEffectStew() {
        StewEffect effect = STEW_EFFECTS.get(random.nextInt(STEW_EFFECTS.size()));
        ItemStack stew = new ItemStack(Material.SUSPICIOUS_STEW);
        if (stew.getItemMeta() instanceof SuspiciousStewMeta meta) {
            meta.addCustomEffect(new PotionEffect(effect.type(), effect.durationTicks(), 0), true);
            meta.setDisplayName(ChatColor.LIGHT_PURPLE + "Podejrzana potrawka");
            meta.setLore(List.of(
                    ChatColor.GRAY + "Efekt: " + ChatColor.WHITE + effect.name(),
                    ChatColor.GRAY + "Czas działania: " + ChatColor.WHITE + formatDuration(effect.durationTicks())
            ));
            stew.setItemMeta(meta);
        }
        return stew;
    }

    private String formatDuration(int ticks) {
        if (ticks < 20) return "0,35 s";
        return (ticks / 20) + " s";
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof SoupHolder) event.setCancelled(true);
    }

    private ItemStack item(Material material, String name, List<String> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta(); meta.setDisplayName(name); meta.setLore(lore); stack.setItemMeta(meta);
        return stack;
    }

    private String color(String value) { return ChatColor.translateAlternateColorCodes('&', value == null ? "" : value); }
}
