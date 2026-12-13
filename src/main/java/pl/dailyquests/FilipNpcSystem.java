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
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;

import java.io.*;
import java.sql.*;
import java.util.*;

public final class FilipNpcSystem implements Listener {
    private static final String TITLE = ChatColor.DARK_AQUA + "FILIP SZNUPACZ — WSPÓLNY MAGAZYN";
    private static final int PAGE_SIZE = 45;
    private static final String[] GREETINGS = {
            "Witaj, wędrowcze! Masz coś, czym chciałbyś się podzielić?",
            "U mnie nic się nie zmarnuje. Wspólny magazyn stoi otworem!",
            "Szukasz zapasów? Rozejrzyj się, może ktoś zostawił coś przydatnego.",
            "Razem możemy zgromadzić całkiem pokaźne zapasy!",
            "Witaj! Pamiętaj, że z magazynu może korzystać każdy."
    };
    private final Random random = new Random();
    private final DailyQuestsPlugin plugin;
    private final Connection db;
    private final SharedStorageStore storage;
    private final NamespacedKey npcKey;
    private final File npcFile;

    private record StoredItem(long id, String data, ItemStack item) { }

    private static final class StorageMenu implements InventoryHolder {
        final UUID playerId;
        final int page;
        final List<StoredItem> items;
        private Inventory inventory;

        StorageMenu(UUID playerId, int page, List<StoredItem> items) {
            this.playerId = playerId;
            this.page = page;
            this.items = List.copyOf(items);
        }

        @Override public Inventory getInventory() { return inventory; }
    }

    private final Set<UUID> playersInNpcRange = new HashSet<>();
    private final Map<UUID, Long> lastAmbientMessage = new HashMap<>();
    private final Map<UUID, Long> lastWarning = new HashMap<>();
    private static final long AMBIENT_COOLDOWN_MS = 20_000L;
    private static final String[] AMBIENT_LINES = {
            "O, witaj! Wspólny magazyn rośnie w siłę dzięki takim jak ty.",
            "Nie wszystko, co niepotrzebne jednemu, jest zbędne dla drugiego.",
            "Masz coś na wymianę? A może szukasz drobiazgu na wyprawę?",
            "Pamiętaj, dobry zapas to połowa sukcesu.",
            "Kto dzieli się z innymi, ten nigdy nie zostaje z pustymi rękami.",
            "Czasem w magazynie można znaleźć prawdziwe skarby."
    };
    private static final String[] WARNING_LINES = {
            "Hej! Ten magazynier nie jest workiem treningowym!",
            "Spokojnie, przyjacielu. Ręce trzymaj przy sobie.",
            "Jeśli masz tyle energii, pomóż lepiej uzupełnić zapasy!",
            "Auć... a ja tu tylko pilnuję wspólnego dobra."
    };

    FilipNpcSystem(DailyQuestsPlugin plugin) {
        this.plugin = plugin;
        this.db = plugin.database();
        this.storage = new SharedStorageStore(db, plugin.getLogger());
        this.npcKey = new NamespacedKey(plugin, "filip_npc");
        this.npcFile = new File(plugin.getDataFolder(), "filip_npc.yml");
        try (Statement statement = db.createStatement()) {
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS filip_shared_items (id INTEGER PRIMARY KEY AUTOINCREMENT, item_data TEXT NOT NULL, deposited_at INTEGER NOT NULL)");
        } catch (SQLException ex) {
            plugin.getLogger().severe("Nie można utworzyć wspólnego magazynu Filipa: " + ex.getMessage());
        }
        restoreNpc();
        startAmbientTask();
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
            plugin.getLogger().warning("Odtworzenie Filipa zostało anulowane; zachowano poprzedni zapis NPC.");
            return;
        }
        configure(villager, yaml.getString("name", "Filip Sznupacz"));
        villager.teleport(location);
        yaml.set("uuid", villager.getUniqueId().toString());
        if (save(yaml)) removeOtherNpcs(villager.getUniqueId());
        else if (spawned) villager.remove();
    }

    void spawnAt(Location location, java.util.function.Consumer<String> reply) {
        if (location.getWorld() == null) return;
        YamlConfiguration yaml = NpcStateFiles.load(npcFile, plugin.getLogger());
        if (yaml == null || !loadSavedNpcChunk(yaml)) {
            reply.accept(ChatColor.RED + "Nie można odczytać poprzedniego położenia Filipa. Poprzedni NPC został zachowany.");
            return;
        }
        String name = yaml.getString("name", "Filip Sznupacz");
        Villager villager = (Villager) location.getWorld().spawnEntity(location, EntityType.VILLAGER);
        if (!villager.isValid()) {
            reply.accept(ChatColor.RED + "Postawienie Filipa zostało anulowane. Poprzedni NPC został zachowany.");
            return;
        }
        configure(villager, name);
        yaml.set("world", location.getWorld().getName());
        yaml.set("x", location.getX()); yaml.set("y", location.getY()); yaml.set("z", location.getZ());
        yaml.set("yaw", location.getYaw()); yaml.set("pitch", location.getPitch());
        yaml.set("uuid", villager.getUniqueId().toString()); yaml.set("name", name);
        if (!save(yaml)) {
            villager.remove();
            reply.accept(ChatColor.RED + "Nie udało się zapisać ustawień Filipa. Poprzedni NPC został zachowany.");
            return;
        }
        removeOtherNpcs(villager.getUniqueId());
        playersInNpcRange.clear();
        reply.accept(ChatColor.GREEN + "Postawiono Filipa Sznupacza.");
    }

    private void configure(Villager villager, String name) {
        if (villager.isInsideVehicle()) villager.leaveVehicle();
        villager.setAI(false); villager.setInvulnerable(true); villager.setPersistent(true);
        villager.setRemoveWhenFarAway(false); villager.setCanPickupItems(false); villager.setCollidable(false);
        villager.setProfession(Villager.Profession.LIBRARIAN);
        villager.setCustomName(ChatColor.AQUA + "✦ " + ChatColor.WHITE + color(name) + ChatColor.AQUA + " ✦");
        villager.setCustomNameVisible(true);
        villager.getPersistentDataContainer().set(npcKey, PersistentDataType.BYTE, (byte) 1);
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
        for (World world : Bukkit.getWorlds()) for (Entity entity : world.getEntities()) {
            if (!entity.getUniqueId().equals(keep) && entity instanceof Villager villager
                    && villager.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) villager.remove();
        }
    }

    void renameNpc(String name, java.util.function.Consumer<String> reply) {
        if (!npcFile.exists()) { reply.accept(ChatColor.RED + "Filip nie jest jeszcze postawiony."); return; }
        YamlConfiguration yaml = NpcStateFiles.load(npcFile, plugin.getLogger());
        if (yaml == null) { reply.accept(ChatColor.RED + "Nie można odczytać ustawień Filipa."); return; }
        yaml.set("name", name);
        if (!save(yaml)) { reply.accept(ChatColor.RED + "Nie udało się zapisać nowej nazwy Filipa."); return; }
        Entity entity = findNpc(yaml); if (entity instanceof Villager villager) configure(villager, name);
        reply.accept(ChatColor.GREEN + "Zmieniono nazwę Filipa na: " + color(name));
    }

    void teleport(Player player) {
        if (!npcFile.exists()) { player.sendMessage(ChatColor.RED + "Filip nie jest jeszcze postawiony."); return; }
        YamlConfiguration yaml = NpcStateFiles.load(npcFile, plugin.getLogger());
        Entity entity = yaml == null ? null : findNpc(yaml);
        if (entity == null) { player.sendMessage(ChatColor.RED + "Nie znaleziono Filipa."); return; }
        player.teleport(entity.getLocation());
    }

    private Entity findNpc(YamlConfiguration yaml) {
        if (!loadSavedNpcChunk(yaml)) return null;
        try {
            String id = yaml.getString("uuid", "");
            Entity entity = id.isBlank() ? null : Bukkit.getEntity(UUID.fromString(id));
            return entity instanceof Villager && entity.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)
                    ? entity : null;
        }
        catch (IllegalArgumentException ex) { return null; }
    }

    private boolean loadSavedNpcChunk(YamlConfiguration yaml) {
        if (!npcFile.exists()) return true;
        World world = Bukkit.getWorld(yaml.getString("world", ""));
        if (world == null || !yaml.contains("x") || !yaml.contains("y") || !yaml.contains("z")) return false;
        return world.getChunkAt((int) Math.floor(yaml.getDouble("x")) >> 4,
                (int) Math.floor(yaml.getDouble("z")) >> 4).load();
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
        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_TRADE, 0.8f, 1.05f);
        say(player, GREETINGS[random.nextInt(GREETINGS.length)]);
        open(player, 0);
    }

    @EventHandler
    public void onMount(EntityMountEvent event) {
        if (!event.getEntity().getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)
                && !event.getMount().getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) return;
        event.setCancelled(true);
        if (event.getEntity().isInsideVehicle()) event.getEntity().leaveVehicle();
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
            YamlConfiguration yaml = NpcStateFiles.load(npcFile, plugin.getLogger());
            if (yaml == null) return;
            String savedUuid = yaml.getString("uuid", "");
            if (savedUuid.isBlank()) return;
            Entity entity;
            try { entity = Bukkit.getEntity(UUID.fromString(savedUuid)); }
            catch (IllegalArgumentException ex) { return; }
            if (!(entity instanceof Villager villager) || !villager.isValid()) return;
            World savedWorld = Bukkit.getWorld(yaml.getString("world", ""));
            if (savedWorld == null || villager.getWorld() != savedWorld) return;

            Location anchor = new Location(savedWorld, yaml.getDouble("x"), yaml.getDouble("y"),
                    yaml.getDouble("z"), (float) yaml.getDouble("yaw"), 0.0f);
            villager.setAI(false);
            villager.setVelocity(new Vector(0, 0, 0));
            if (villager.getLocation().distanceSquared(anchor) > 0.0025) villager.teleport(anchor);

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
        player.sendMessage(ChatColor.AQUA + "Filip Sznupacz" + ChatColor.DARK_GRAY + " » "
                + ChatColor.WHITE + message);
    }

    private void open(Player player, int page) {
        final long count;
        final int pagesCount, safePage;
        final List<StoredItem> items;
        try {
            count = countItems();
            pagesCount = (int) Math.max(1, Math.min(Integer.MAX_VALUE, (count + PAGE_SIZE - 1) / PAGE_SIZE));
            safePage = Math.max(0, Math.min(page, pagesCount - 1));
            items = loadPage(safePage);
        } catch (SQLException ex) {
            plugin.getLogger().warning("Błąd odczytu magazynu Filipa: " + ex.getMessage());
            player.sendMessage(ChatColor.RED + "Magazyn jest chwilowo niedostępny. Spróbuj ponownie.");
            return;
        }
        StorageMenu menu = new StorageMenu(player.getUniqueId(), safePage, items);
        Inventory inventory = Bukkit.createInventory(menu, 54, TITLE);
        menu.inventory = inventory;
        for (int i = 0; i < items.size() && i < PAGE_SIZE; i++) inventory.setItem(i, items.get(i).item().clone());
        inventory.setItem(45, item(Material.HOPPER, ChatColor.GREEN + "Jak zdeponować?",
                List.of(ChatColor.GRAY + "Przenieś przedmiot ze swojego ekwipunku",
                        ChatColor.GRAY + "do tego okna, używając SHIFT + klik.",
                        ChatColor.GRAY + "Lewy klik: odbierz cały stos.",
                        ChatColor.GRAY + "Prawy klik: odbierz 1 sztukę.")));
        inventory.setItem(48, item(Material.ARROW, ChatColor.YELLOW + "Poprzednia strona", List.of()));
        inventory.setItem(49, item(Material.BOOK, ChatColor.AQUA + "WSPÓLNY MAGAZYN",
                List.of(ChatColor.GRAY + "Strona " + (safePage + 1) + " / " + pagesCount,
                        ChatColor.GRAY + "Łącznie stosów: " + count,
                        ChatColor.DARK_GRAY + "Każdy gracz może wpłacać i wypłacać.")));
        inventory.setItem(50, item(Material.ARROW, ChatColor.YELLOW + "Następna strona", List.of()));
        inventory.setItem(53, item(Material.BARRIER, ChatColor.RED + "Zamknij", List.of()));
        player.openInventory(inventory);
    }

    private long countItems() throws SQLException {
        try (Statement statement = db.createStatement(); ResultSet result = statement.executeQuery("SELECT COUNT(*) FROM filip_shared_items")) {
            return result.next() ? result.getLong(1) : 0;
        }
    }

    private List<StoredItem> loadPage(int page) throws SQLException {
        List<StoredItem> result = new ArrayList<>();
        try (PreparedStatement query = db.prepareStatement(
                "SELECT id,item_data FROM filip_shared_items ORDER BY id LIMIT ? OFFSET ?")) {
            query.setInt(1, PAGE_SIZE); query.setLong(2, (long) page * PAGE_SIZE);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    long id = rows.getLong(1);
                    String data = rows.getString(2);
                    try { result.add(new StoredItem(id, data, deserialize(data))); }
                    catch (Exception ex) { plugin.getLogger().warning("Pominięto uszkodzony wpis " + id + " w magazynie Filipa: " + ex.getMessage()); }
                }
            }
        }
        return result;
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof StorageMenu menu)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!menu.playerId.equals(player.getUniqueId())) return;
        switch (event.getClick()) {
            case LEFT, RIGHT, SHIFT_LEFT, SHIFT_RIGHT -> { }
            default -> { return; }
        }
        int raw = event.getRawSlot();
        if (event.getClickedInventory() == player.getInventory()) {
            ItemStack clicked = event.getCurrentItem();
            if (!event.isShiftClick() || clicked == null || clicked.getType().isAir() || clicked.getAmount() <= 0) return;
            int slot = event.getSlot();
            ItemStack expected = clicked.clone();
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (isViewing(player, menu)) deposit(player, menu, slot, expected);
            });
            return;
        }
        if (raw < 0 || raw >= 54) return;
        boolean oneItem = event.isRightClick();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!isViewing(player, menu)) return;
            if (raw == 48) { open(player, menu.page - 1); return; }
            if (raw == 50) { open(player, menu.page + 1); return; }
            if (raw == 53) { player.closeInventory(); return; }
            if (raw < PAGE_SIZE && raw < menu.items.size()) withdraw(player, menu, menu.items.get(raw), oneItem);
        });
    }

    private boolean isViewing(Player player, StorageMenu menu) {
        return player.isOnline() && player.getOpenInventory().getTopInventory().getHolder() == menu;
    }

    private void deposit(Player player, StorageMenu menu, int slot, ItemStack expected) {
        ItemStack[] original = QuestNpcSystem.cloneContents(player.getInventory().getStorageContents());
        if (slot < 0 || slot >= original.length || !expected.equals(original[slot])) return;
        ItemStack[] remaining = QuestNpcSystem.cloneContents(original);
        remaining[slot] = null;
        try {
            boolean deposited = storage.deposit(serialize(expected),
                    () -> player.getInventory().setStorageContents(remaining),
                    () -> player.getInventory().setStorageContents(original));
            if (!deposited) throw new SQLException("Nie zapisano stosu w magazynie");
        } catch (SQLException | IOException | RuntimeException ex) {
            plugin.getLogger().warning("Nie udało się zdeponować przedmiotu u Filipa: " + ex.getMessage());
            player.sendMessage(ChatColor.RED + "Nie udało się zdeponować przedmiotu.");
            return;
        }
        player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.5f, 1.1f);
        open(player, menu.page);
    }

    private void withdraw(Player player, StorageMenu menu, StoredItem selected, boolean oneItem) {
        ItemStack original = selected.item().clone();
        int amountToTake = oneItem ? 1 : original.getAmount();
        ItemStack simulated = original.clone();
        simulated.setAmount(amountToTake);
        Inventory preview = Bukkit.createInventory(null, 36);
        ItemStack[] currentContents = QuestNpcSystem.cloneContents(player.getInventory().getStorageContents());
        preview.setStorageContents(QuestNpcSystem.cloneContents(currentContents));
        Map<Integer, ItemStack> overflow = preview.addItem(simulated.clone());
        if (!overflow.isEmpty()) {
            player.sendMessage(ChatColor.RED + "Zwolnij miejsce w ekwipunku, aby odebrać ten przedmiot.");
            return;
        }
        try {
            String remainingData = null;
            if (amountToTake < original.getAmount()) {
                original.setAmount(original.getAmount() - amountToTake);
                remainingData = serialize(original);
            }
            ItemStack[] after = QuestNpcSystem.cloneContents(preview.getStorageContents());
            boolean withdrawn = storage.withdraw(selected.id(), selected.data(), remainingData,
                    () -> player.getInventory().setStorageContents(after),
                    () -> player.getInventory().setStorageContents(currentContents));
            if (!withdrawn) {
                player.sendMessage(ChatColor.YELLOW + "Ten stos został już zmieniony przez innego gracza. Odświeżono magazyn.");
                open(player, menu.page);
                return;
            }
        } catch (SQLException | IOException | RuntimeException ex) {
            plugin.getLogger().warning("Nie udało się wypłacić przedmiotu z magazynu Filipa: " + ex.getMessage());
            player.sendMessage(ChatColor.RED + "Nie udało się wypłacić przedmiotu.");
            return;
        }
        player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.7f, 0.9f);
        open(player, menu.page);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof StorageMenu)) return;
        event.setCancelled(true);
    }

    private String serialize(ItemStack item) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (BukkitObjectOutputStream output = new BukkitObjectOutputStream(bytes)) { output.writeObject(item); }
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    private ItemStack deserialize(String encoded) throws IOException, ClassNotFoundException {
        byte[] bytes = Base64.getDecoder().decode(encoded);
        try (BukkitObjectInputStream input = new BukkitObjectInputStream(new ByteArrayInputStream(bytes))) {
            Object value = input.readObject();
            if (!(value instanceof ItemStack item)) throw new IOException("Nieprawidłowy typ przedmiotu");
            if (item.getType().isAir() || !item.getType().isItem() || item.getAmount() <= 0)
                throw new IOException("Nieprawidłowy stos przedmiotu");
            return item;
        }
    }

    private ItemStack item(Material material, String name, List<String> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta(); meta.setDisplayName(name); meta.setLore(lore); stack.setItemMeta(meta);
        return stack;
    }

    private String color(String value) { return ChatColor.translateAlternateColorCodes('&', value == null ? "" : value); }
}
