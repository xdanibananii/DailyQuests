package pl.dailyquests;

import net.kyori.adventure.text.Component;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.block.DoubleChest;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.command.CommandSender;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapCursor;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.NamespacedKey;
import org.bukkit.util.Vector;

import java.io.File;
import java.sql.*;
import java.util.*;

public final class CartographerNpcSystem implements Listener {
    private static final String TITLE = ChatColor.DARK_GRAY + "✦ KRZUSŁAW WĘDROWNY — KRAM KARTOGRAFA ✦";
    private static final int[] SHOP_SLOTS = {20, 22, 24, 29, 31, 33};
    private final DailyQuestsPlugin plugin;
    private final CrateSystem crates;
    private final Connection db;
    private final boolean storageReady;
    private final NamespacedKey npcKey, mapIdKey, chestIdKey, chestOwnerKey;
    private final File npcFile;
    private final Random random = new Random();
    private final Set<UUID> nearbyPlayers = new HashSet<>();
    private final Map<UUID, Long> lastAmbient = new HashMap<>();
    private final Map<UUID, Long> lastWarning = new HashMap<>();
    private final Set<String> greetedTreasures = new HashSet<>();

    static final class ShopHolder implements InventoryHolder {
        final UUID owner;
        private Inventory inventory;
        ShopHolder(UUID owner) { this.owner = owner; }
        @Override public Inventory getInventory() { return inventory; }
    }

    static final class TreasureMarkerRenderer extends MapRenderer {
        private boolean rendered;
        @Override public void render(MapView map, org.bukkit.map.MapCanvas canvas, Player viewer) {
            if (!rendered) {
                canvas.getCursors().addCursor(new MapCursor((byte) 0, (byte) 0, (byte) 8, MapCursor.Type.RED_MARKER, true));
                rendered = true;
            }
        }
    }

    private record MapOffer(String id, String name, Material icon, Material currency,
                            int itemCost, int starCost, String tier, String description) { }

    private static final List<MapOffer> OFFERS = List.of(
            new MapOffer("wanderer", "Mapa włóczęgi", Material.MAP, Material.IRON_INGOT, 32, 0, "COMMON",
                    "Pierwszy krok ku przygodzie. Podobno nawet zwykłe wzgórza skrywają sekrety."),
            new MapOffer("seeker", "Mapa poszukiwacza", Material.FILLED_MAP, Material.GOLD_INGOT, 16, 0, "UNCOMMON",
                    "Prowadzi do miejsca, w którym można znaleźć coś więcej niż stare kości."),
            new MapOffer("explorer", "Mapa odkrywcy", Material.COMPASS, Material.EMERALD, 12, 0, "RARE",
                    "Dla tych, którzy nie boją się zejść z utartego szlaku."),
            new MapOffer("forgotten", "Mapa zapomniana", Material.PAPER, null, 0, 5, "EPIC",
                    "Stare pergaminy wspominają o skarbach, o których świat dawno zapomniał."),
            new MapOffer("ancient", "Mapa pradawna", Material.MAP, null, 0, 10, "LEGENDARY",
                    "Jej znaki pochodzą z czasów, gdy królestwa dopiero powstawały."),
            new MapOffer("legendary", "Mapa legendarna", Material.FILLED_MAP, null, 0, 20, "MYTHIC",
                    "Niewielu widziało taką mapę. Jeszcze mniej wróciło z jej wyprawy.")
    );

    private static final String[] AMBIENT_LINES = {
            "Nie szukaj drogi na skróty, wędrowcze. Najpiękniejsze skarby leżą na końcu najdłuższych szlaków.",
            "Mam tu mapy starsze niż niejedno królestwo. Niektóre nawet wskazują prawdziwe miejsca!",
            "Słyszałem o skrzyni ukrytej pod warstwą ziemi. Albo to była moja własna spiżarnia...",
            "Kompas nie kłamie. Co najwyżej czasem nie mówi całej prawdy.",
            "Widziałem ruiny, których nie ma na żadnej mapie. I mapy, które prowadzą do ruin, których nie ma.",
            "Jeśli usłyszysz szepty spod ziemi, to pewnie wiatr. A jeśli nie — kop głębiej!",
            "Najlepszy kartograf zna nie tylko drogę do skarbu, ale i drogę powrotną.",
            "Mam przeczucie, że dziś ktoś odkryje coś, o czym bardowie będą śpiewać przez lata.",
            "Nie każda plama na pergaminie to atrament. Czasem to ślad po bardzo starym obiedzie.",
            "Wyruszaj śmiało! Tylko nie zapomnij kilofa. Mapy samej skrzyni nie wykopią."
    };

    private static final String[] GREETINGS = {
            "A witaj, podróżniku! Szukasz drogi, czy może czegoś, co warto przy tej drodze znaleźć?",
            "Krzusław Wędrowny, kartograf do usług. Mam mapy, których nie powstydziłby się sam królewski odkrywca.",
            "Podejdź bliżej! Każda z tych map prowadzi do prawdziwego skarbu. O ile dobrze pamiętam...",
            "Oho, nowa twarz! Wyglądasz na kogoś, kto potrafi odróżnić północ od własnego nosa.",
            "Witaj! Mam coś dla poszukiwaczy przygód, kolekcjonerów i tych, którym zwyczajnie brakuje żelaza."
    };

    private static final String[] PURCHASE_LINES = {
            "Doskonały wybór! Niech mapa prowadzi cię ku chwale i bogactwu.",
            "Umowa stoi! Trzymaj pergamin i nie zgub go po drodze.",
            "Ha! Czuję, że ta wyprawa zapisze się w kronikach.",
            "Ostrożnie z tą mapą. Papier stary, ale wskazówki wciąż aktualne.",
            "Niech ci sprzyjają gwiazdy, wędrowcze. I obyś zabrał wystarczająco dużo kilofów."
    };

    CartographerNpcSystem(DailyQuestsPlugin plugin, CrateSystem crates) {
        this.plugin = plugin;
        this.crates = crates;
        this.db = plugin.database();
        this.npcKey = new NamespacedKey(plugin, "cartographer_npc");
        this.mapIdKey = new NamespacedKey(plugin, "dq_treasure_map");
        this.chestIdKey = new NamespacedKey(plugin, "dq_treasure_id");
        this.chestOwnerKey = new NamespacedKey(plugin, "dq_treasure_owner");
        this.npcFile = new File(plugin.getDataFolder(), "cartographer_npc.yml");
        boolean ready = false;
        try {
            initializeSchema(db);
            ready = true;
        } catch (SQLException ex) {
            plugin.getLogger().severe("Nie można utworzyć tabeli map skarbów: " + ex.getMessage());
        }
        this.storageReady = ready;
        restoreMapRenderers();
        restoreNpc();
        startAmbientTask();
    }

    static void initializeSchema(Connection db) throws SQLException {
        try (Statement statement = db.createStatement()) {
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS dq_treasure_maps (map_id TEXT PRIMARY KEY, owner_uuid TEXT NOT NULL, world TEXT NOT NULL, x INTEGER NOT NULL, y INTEGER NOT NULL, z INTEGER NOT NULL, tier TEXT NOT NULL, claimed INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL, map_view_id INTEGER NOT NULL DEFAULT -1, discovered INTEGER NOT NULL DEFAULT 0)");
        }
        Set<String> columns = new HashSet<>();
        try (Statement statement = db.createStatement(); ResultSet result = statement.executeQuery("PRAGMA table_info(dq_treasure_maps)")) {
            while (result.next()) columns.add(result.getString("name"));
        }
        try (Statement statement = db.createStatement()) {
            if (!columns.contains("map_view_id")) statement.executeUpdate("ALTER TABLE dq_treasure_maps ADD COLUMN map_view_id INTEGER NOT NULL DEFAULT -1");
            if (!columns.contains("discovered")) statement.executeUpdate("ALTER TABLE dq_treasure_maps ADD COLUMN discovered INTEGER NOT NULL DEFAULT 0");
        }
    }

    void spawnAt(Location location, java.util.function.Consumer<String> reply) {
        if (location.getWorld() == null) return;
        org.bukkit.configuration.file.YamlConfiguration yaml = readNpc();
        if (yaml == null || !loadSavedNpcChunk(yaml)) {
            reply.accept(ChatColor.RED + "Nie można odczytać poprzedniej lokalizacji Krzusława. Sprawdź plik NPC i dostępność świata.");
            return;
        }
        Villager villager = (Villager) location.getWorld().spawnEntity(location, EntityType.VILLAGER);
        if (!villager.isValid()) {
            villager.remove();
            reply.accept(ChatColor.RED + "Postawienie Krzusława zostało anulowane. Poprzedni NPC pozostaje bez zmian.");
            return;
        }
        String name = yaml.getString("name", "Krzusław Wędrowny");
        configure(villager, name);
        yaml.set("name", name);
        yaml.set("world", location.getWorld().getName());
        yaml.set("x", location.getX()); yaml.set("y", location.getY()); yaml.set("z", location.getZ());
        yaml.set("yaw", location.getYaw()); yaml.set("pitch", location.getPitch());
        yaml.set("uuid", villager.getUniqueId().toString());
        if (!saveNpc(yaml)) {
            villager.remove();
            reply.accept(ChatColor.RED + "Nie zapisano nowej lokalizacji Krzusława. Poprzedni NPC pozostaje bez zmian.");
            return;
        }
        removeNpcEntitiesExcept(villager.getUniqueId());
        reply.accept(ChatColor.GREEN + "Krzusław Wędrowny otworzył swój kram kartograficzny.");
    }

    private void restoreNpc() {
        if (!npcFile.exists()) return;
        org.bukkit.configuration.file.YamlConfiguration yaml = readNpc();
        if (yaml == null) return;
        World world = Bukkit.getWorld(yaml.getString("world", ""));
        if (world == null || !yaml.contains("x")) return;
        Location location = npcLocation(yaml, world);
        world.getChunkAt(location).load();
        Entity existing = null;
        try {
            String uuid = yaml.getString("uuid", "");
            if (!uuid.isBlank()) existing = Bukkit.getEntity(UUID.fromString(uuid));
        } catch (IllegalArgumentException ignored) { }
        if (existing instanceof Villager villager && villager.isValid()
                && villager.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) {
            configure(villager, yaml.getString("name", "Krzusław Wędrowny"));
            return;
        }
        if (existing != null) {
            plugin.getLogger().warning("Zapisany UUID Krzusława wskazuje inną encję; nie zmieniono jej.");
            return;
        }
        Villager villager = (Villager) world.spawnEntity(location, EntityType.VILLAGER);
        if (!villager.isValid()) {
            villager.remove();
            plugin.getLogger().warning("Odtworzenie Krzusława zostało anulowane.");
            return;
        }
        configure(villager, yaml.getString("name", "Krzusław Wędrowny"));
        yaml.set("uuid", villager.getUniqueId().toString());
        if (!saveNpc(yaml)) villager.remove();
    }

    private void configure(Villager villager, String name) {
        if (villager.isInsideVehicle()) villager.leaveVehicle();
        villager.setAI(false);
        villager.setInvulnerable(true);
        villager.setPersistent(true);
        villager.setRemoveWhenFarAway(false);
        villager.setCollidable(false);
        villager.setCanPickupItems(false);
        villager.setProfession(Villager.Profession.CARTOGRAPHER);
        villager.setCustomName(ChatColor.GOLD + "✦ " + ChatColor.YELLOW + color(name) + ChatColor.GOLD + " ✦");
        villager.setCustomNameVisible(true);
        villager.getPersistentDataContainer().set(npcKey, PersistentDataType.BYTE, (byte) 1);
    }

    private void startAmbientTask() {
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!npcFile.exists()) { nearbyPlayers.clear(); return; }
            org.bukkit.configuration.file.YamlConfiguration yaml = readNpc();
            if (yaml == null) return;
            World world = Bukkit.getWorld(yaml.getString("world", ""));
            if (world == null) { nearbyPlayers.clear(); return; }
            Entity entity;
            try { entity = Bukkit.getEntity(UUID.fromString(yaml.getString("uuid", ""))); }
            catch (Exception ex) { nearbyPlayers.clear(); return; }
            if (!(entity instanceof Villager villager) || !villager.isValid()
                    || !villager.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) return;
            Location anchor = npcLocation(yaml, world);
            villager.setAI(false);
            villager.setVelocity(new Vector(0, 0, 0));
            if (villager.getWorld() != world || villager.getLocation().distanceSquared(anchor) > 0.0025) {
                if (!villager.teleport(anchor)) return;
            }
            Player nearest = null;
            double nearestDistance = Double.MAX_VALUE;
            for (Player player : world.getPlayers()) {
                double distance = player.getLocation().distanceSquared(villager.getLocation());
                if (distance < nearestDistance) { nearest = player; nearestDistance = distance; }
            }
            if (nearest != null) {
                Location p = nearest.getLocation(), n = villager.getLocation();
                double dx = p.getX() - n.getX(), dz = p.getZ() - n.getZ();
                if (dx * dx + dz * dz > 0.0001)
                    villager.setRotation((float) Math.toDegrees(Math.atan2(-dx, dz)), 0.0f);
            }
            Set<UUID> current = new HashSet<>();
            for (Player player : world.getPlayers()) {
                if (player.getLocation().distanceSquared(villager.getLocation()) > 25.0) continue;
                UUID id = player.getUniqueId();
                current.add(id);
                if (nearbyPlayers.add(id)) {
                    long now = System.currentTimeMillis();
                    if (now - lastAmbient.getOrDefault(id, 0L) >= 20_000L) {
                        lastAmbient.put(id, now);
                        say(player, AMBIENT_LINES[random.nextInt(AMBIENT_LINES.length)]);
                        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.55f, 1.25f);
                    }
                }
            }
            nearbyPlayers.retainAll(current);
        }, 20L, 10L);
    }

    private void say(Player player, String message) {
        player.sendMessage(ChatColor.GOLD + "Krzusław Wędrowny" + ChatColor.DARK_GRAY + " » "
                + ChatColor.YELLOW + message);
    }

    @EventHandler public void onNpcInteract(PlayerInteractEntityEvent event) {
        if (event.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) return;
        if (!event.getRightClicked().getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) return;
        event.setCancelled(true);
        Player player = event.getPlayer();
        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_TRADE, 0.8f, 1.1f);
        say(player, GREETINGS[random.nextInt(GREETINGS.length)]);
        openShop(player);
    }

    private void openShop(Player player) {
        ShopHolder holder = new ShopHolder(player.getUniqueId());
        Inventory inv = Bukkit.createInventory(holder, 54, TITLE);
        holder.inventory = inv;
        ItemStack dark = item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        ItemStack accent = item(Material.YELLOW_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < 54; i++) inv.setItem(i, dark);
        for (int i = 0; i < 9; i++) { inv.setItem(i, accent); inv.setItem(45 + i, accent); }
        for (int row = 1; row < 5; row++) {
            inv.setItem(row * 9, accent);
            inv.setItem(row * 9 + 8, accent);
        }
        inv.setItem(4, item(Material.WRITABLE_BOOK, ChatColor.GOLD + "✦ KRAM KRZUSŁAWA ✦",
                List.of(ChatColor.GRAY + "Wybierz mapę i wyrusz na poszukiwanie skarbu.",
                        ChatColor.DARK_GRAY + "━━━━━━━━━━━━━━━━━━━━",
                        ChatColor.YELLOW + "Twoje gwiazdki: " + crates.getStars(player.getUniqueId()) + " ★",
                        ChatColor.GRAY + "Każda mapa prowadzi do osobistej skrzyni.",
                        ChatColor.DARK_GRAY + "Skarby czekają w głębi dzikich ostępów.")));
        for (int i = 0; i < OFFERS.size(); i++) {
            MapOffer offer = OFFERS.get(i);
            ChatColor tierColor = tierColor(offer.tier());
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + offer.description());
            lore.add("");
            lore.add(tierColor + "RZADKOŚĆ: " + offer.tier());
            lore.add(ChatColor.DARK_GRAY + "━━━━━━━━━━━━━━━━━━━━");
            if (offer.starCost() > 0)
                lore.add(ChatColor.GOLD + "Cena: " + ChatColor.YELLOW + offer.starCost() + " ★");
            else
                lore.add(ChatColor.GOLD + "Cena: " + ChatColor.WHITE + offer.itemCost() + " × " + pretty(offer.currency()));
            lore.add(ChatColor.GRAY + "Posiadasz: " + ChatColor.WHITE
                    + (offer.starCost() > 0 ? crates.getStars(player.getUniqueId())
                    : count(player, offer.currency())) + (offer.starCost() > 0 ? " ★" : " szt."));
            lore.add("");
            lore.add(ChatColor.YELLOW + "Kliknij, aby kupić mapę.");
            inv.setItem(SHOP_SLOTS[i], item(offer.icon(), tierColor + "✦ " + offer.name(), lore));
        }
        inv.setItem(48, item(Material.NETHER_STAR, ChatColor.GOLD + "TWOJE GWIAZDKI",
                List.of(ChatColor.YELLOW.toString() + crates.getStars(player.getUniqueId()) + " ★",
                        ChatColor.GRAY + "Lepsze mapy kupisz za gwiazdki",
                        ChatColor.DARK_GRAY + "Zdobywaj je za codzienne zadania.")));
        inv.setItem(50, item(Material.BARRIER, ChatColor.RED + "ZAMKNIJ KRAM", List.of(ChatColor.GRAY + "Do zobaczenia na szlaku!")));
        player.openInventory(inv);
    }

    @EventHandler public void onShopClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof ShopHolder holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!holder.owner.equals(player.getUniqueId())) return;
        int raw = event.getRawSlot();
        if (raw == 50) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (sameShop(player, holder)) player.closeInventory();
            });
            return;
        }
        for (int i = 0; i < SHOP_SLOTS.length; i++) {
            if (raw == SHOP_SLOTS[i]) {
                MapOffer offer = OFFERS.get(i);
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (sameShop(player, holder)) purchase(player, offer);
                });
                return;
            }
        }
    }

    private boolean sameShop(Player player, ShopHolder holder) {
        return player.isOnline() && player.getOpenInventory().getTopInventory().getHolder() == holder;
    }

    @EventHandler public void onShopDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ShopHolder) event.setCancelled(true);
    }

    private void purchase(Player player, MapOffer offer) {
        if (!storageReady) {
            say(player, "Kram map jest chwilowo niedostępny. Spróbuj ponownie później.");
            return;
        }
        if (player.getGameMode() != GameMode.SURVIVAL) {
            say(player, "Mapy możesz kupować w trybie Survival.");
            return;
        }
        if (player.getWorld().getEnvironment() != World.Environment.NORMAL) {
            say(player, "Moje mapy prowadzą przez ziemie Nadziemia. Wróć do zwykłego świata, a znajdziemy ci wyprawę.");
            return;
        }
        if (!hasMapSpace(player)) {
            say(player, "Zrób nieco miejsca w plecaku. Nie chcę, żeby cenna mapa wylądowała w błocie.");
            openShop(player);
            return;
        }
        if (offer.starCost() > 0 && crates.getStars(player.getUniqueId()) < offer.starCost()) {
            say(player, "Brakuje ci gwiazdek, wędrowcze. Ta mapa kosztuje " + offer.starCost() + " ★.");
            openShop(player);
            return;
        }
        if (offer.starCost() == 0 && count(player, offer.currency()) < offer.itemCost()) {
            say(player, "Nie masz przy sobie wymaganej zapłaty. Potrzebuję " + offer.itemCost()
                    + " szt. " + pretty(offer.currency()) + ".");
            openShop(player);
            return;
        }
        Location treasure = findTreasureLocation(player, offer);
        if (treasure == null) {
            say(player, "Dziś szlaki są wyjątkowo kapryśne. Nie znalazłem bezpiecznego miejsca na skarb — spróbuj za chwilę.");
            return;
        }
        String mapId = UUID.randomUUID().toString();
        try {
            // Build the map before reserving payment; keep exact world/inventory snapshots.
            ItemStack map = createTreasureMap(mapId, treasure, offer);
            int mapViewId = ((MapMeta) map.getItemMeta()).getMapView().getId();
            BlockState original = treasure.getBlock().getState();
            WorldRewardDelivery delivery = new WorldRewardDelivery(player);
            boolean purchased = WorldRewardTransaction.complete(db, () -> {
                if (offer.starCost() > 0 && !spendStars(player.getUniqueId(), offer.starCost())) return false;
                insertTreasure(mapId, player.getUniqueId(), treasure, offer, mapViewId);
                return true;
            }, () -> {
                if (offer.starCost() == 0) delivery.remove(offer.currency(), offer.itemCost());
                placeTreasure(mapId, player.getUniqueId(), treasure, offer);
                delivery.add(map, false);
            }, () -> {
                try {
                    if (!original.update(true, false)) throw new IllegalStateException("Nie odtworzono bloku pod skarbem");
                } finally { delivery.restore(); }
            });
            if (!purchased) {
                say(player, "Brakuje ci gwiazdek, wędrowcze. Ta mapa kosztuje " + offer.starCost() + " ★.");
                return;
            }
        } catch (Exception ex) {
            plugin.getLogger().severe("Nie udało się utworzyć wyprawy dla " + player.getName() + ": " + ex.getMessage());
            for (Throwable suppressed : ex.getSuppressed())
                plugin.getLogger().severe("Błąd odtwarzania wyprawy: " + suppressed.getMessage());
            say(player, "Nie udało się przygotować wyprawy. Sprawdź ekwipunek i spróbuj ponownie później.");
            return;
        }
        // A failed sound/message/menu refresh must never refund a committed purchase.
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.25f);
        say(player, PURCHASE_LINES[random.nextInt(PURCHASE_LINES.length)]);
        player.sendMessage(ChatColor.GRAY + "» " + ChatColor.YELLOW + "Otrzymano: "
                + tierColor(offer.tier()) + offer.name() + ChatColor.GRAY + ". Sprawdź mapę w ekwipunku!");
        openShop(player);
    }

    private ItemStack createTreasureMap(String mapId, Location treasure, MapOffer offer) {
        MapView view = Bukkit.createMap(treasure.getWorld());
        view.setCenterX(treasure.getBlockX());
        view.setCenterZ(treasure.getBlockZ());
        view.setScale(switch (offer.tier()) {
            case "UNCOMMON" -> MapView.Scale.CLOSEST;
            case "RARE" -> MapView.Scale.CLOSE;
            case "EPIC" -> MapView.Scale.NORMAL;
            case "LEGENDARY", "MYTHIC" -> MapView.Scale.FAR;
            default -> MapView.Scale.CLOSEST;
        });
        view.setTrackingPosition(true);
        view.setUnlimitedTracking(true);
        addMarkerRenderer(view);
        ItemStack stack = new ItemStack(Material.FILLED_MAP);
        MapMeta meta = (MapMeta) stack.getItemMeta();
        meta.setMapView(view);
        meta.setDisplayName(tierColor(offer.tier()) + "✦ " + offer.name());
        meta.setLore(List.of(ChatColor.GRAY + "Mapa prowadząca do ukrytego skarbu.",
                ChatColor.GRAY + "Świat: " + treasure.getWorld().getName(),
                ChatColor.DARK_GRAY + "Szukaj czerwonego znacznika na mapie.",
                ChatColor.YELLOW + "Wykop skrzynię i odbierz nagrodę!",
                ChatColor.DARK_GRAY + "Wyprawa przypisana do: " + mapId.substring(0, 8)));
        meta.getPersistentDataContainer().set(mapIdKey, PersistentDataType.STRING, mapId);
        stack.setItemMeta(meta);
        return stack;
    }

    private void insertTreasure(String mapId, UUID owner, Location location, MapOffer offer, int mapViewId) throws SQLException {
        try (PreparedStatement insert = db.prepareStatement(
                "INSERT INTO dq_treasure_maps(map_id,owner_uuid,world,x,y,z,tier,claimed,created_at,map_view_id) VALUES(?,?,?,?,?,?,?,0,?,?)")) {
            insert.setString(1, mapId);
            insert.setString(2, owner.toString());
            insert.setString(3, location.getWorld().getName());
            insert.setInt(4, location.getBlockX());
            insert.setInt(5, location.getBlockY());
            insert.setInt(6, location.getBlockZ());
            insert.setString(7, offer.tier());
            insert.setLong(8, System.currentTimeMillis());
            insert.setInt(9, mapViewId);
            insert.executeUpdate();
        }
    }

    private void placeTreasure(String mapId, UUID owner, Location location, MapOffer offer) {
        Block block = location.getBlock();
        block.setType(Material.CHEST, false);
        if (!(block.getState() instanceof Chest chest)) throw new IllegalStateException("Nie utworzono skrzyni skarbu");
        chest.getPersistentDataContainer().set(chestIdKey, PersistentDataType.STRING, mapId);
        chest.getPersistentDataContainer().set(chestOwnerKey, PersistentDataType.STRING, owner.toString());
        if (!chest.update(true, false)) throw new IllegalStateException("Nie zapisano właściciela skrzyni");
        fillTreasure(chest.getBlockInventory(), offer.tier());
    }

    private void addMarkerRenderer(MapView view) {
        if (view.getRenderers().stream().noneMatch(TreasureMarkerRenderer.class::isInstance)) {
            view.addRenderer(new TreasureMarkerRenderer());
        }
    }

    private void restoreMapRenderers() {
        try (PreparedStatement query = db.prepareStatement(
                "SELECT DISTINCT map_view_id FROM dq_treasure_maps WHERE claimed=0 AND map_view_id>=0");
             ResultSet rows = query.executeQuery()) {
            while (rows.next()) {
                MapView view = Bukkit.getMap(rows.getInt(1));
                if (view != null) addMarkerRenderer(view);
            }
        } catch (SQLException ex) {
            plugin.getLogger().warning("Nie udało się odtworzyć znaczników map skarbów: " + ex.getMessage());
        }
    }

    private void fillTreasure(Inventory inventory, String tier) {
        List<ItemStack> loot = new ArrayList<>();

        // Najtańsze mapy zwracają minimum 80% ceny w tym samym surowcu,
        // a losowe bonusy sprawiają, że skrzynia może zwrócić jeszcze więcej.
        if ("COMMON".equals(tier)) {
            loot.add(new ItemStack(Material.IRON_INGOT, 26 + random.nextInt(7))); // 26–32 z 32
            List<Material> bonusPool = List.of(Material.COPPER_INGOT, Material.BREAD,
                    Material.GOLD_NUGGET, Material.LAPIS_LAZULI, Material.IRON_INGOT);
            int bonusStacks = 1 + random.nextInt(2);
            for (int i = 0; i < bonusStacks; i++) {
                Material material = bonusPool.get(random.nextInt(bonusPool.size()));
                int amount = 2 + random.nextInt(5);
                loot.add(new ItemStack(material, Math.min(amount, material.getMaxStackSize())));
            }
        } else if ("UNCOMMON".equals(tier)) {
            loot.add(new ItemStack(Material.GOLD_INGOT, 13 + random.nextInt(4))); // 13–16 z 16
            List<Material> bonusPool = List.of(Material.IRON_INGOT, Material.GOLD_NUGGET,
                    Material.COOKED_BEEF, Material.LAPIS_LAZULI, Material.EXPERIENCE_BOTTLE,
                    Material.EMERALD);
            int bonusStacks = 2 + random.nextInt(2);
            for (int i = 0; i < bonusStacks; i++) {
                Material material = bonusPool.get(random.nextInt(bonusPool.size()));
                int amount = material == Material.EXPERIENCE_BOTTLE
                        ? 1 + random.nextInt(3) : 2 + random.nextInt(4);
                loot.add(new ItemStack(material, Math.min(amount, material.getMaxStackSize())));
            }
        } else {
            int stacks = switch (tier) {
                case "RARE" -> 3;
                case "EPIC", "LEGENDARY" -> 4;
                default -> 5;
            };
            List<Material> pool = switch (tier) {
                case "RARE" -> List.of(Material.DIAMOND, Material.EMERALD, Material.GOLDEN_APPLE,
                        Material.OBSIDIAN, Material.AMETHYST_SHARD);
                case "EPIC" -> List.of(Material.DIAMOND, Material.HEART_OF_THE_SEA,
                        Material.ECHO_SHARD, Material.ANCIENT_DEBRIS, Material.GOLDEN_APPLE);
                case "LEGENDARY" -> List.of(Material.DIAMOND, Material.NETHERITE_SCRAP,
                        Material.HEART_OF_THE_SEA, Material.ECHO_SHARD, Material.GOLDEN_APPLE);
                default -> List.of(Material.NETHERITE_SCRAP, Material.TOTEM_OF_UNDYING,
                        Material.SHULKER_SHELL, Material.DIAMOND, Material.ECHO_SHARD, Material.GOLD_INGOT);
            };
            for (int i = 0; i < stacks; i++) {
                Material material = pool.get(random.nextInt(pool.size()));
                int amount = "RARE".equals(tier) ? 1 + random.nextInt(2) : 1;
                loot.add(new ItemStack(material, Math.min(amount, material.getMaxStackSize())));
            }
        }

        Collections.shuffle(loot);
        for (ItemStack stack : loot) {
            int slot;
            do { slot = random.nextInt(inventory.getSize()); } while (inventory.getItem(slot) != null);
            inventory.setItem(slot, stack);
        }
    }

    private Location findTreasureLocation(Player player, MapOffer offer) {
        World world = player.getWorld().getEnvironment() == World.Environment.NORMAL
                ? player.getWorld() : Bukkit.getWorlds().stream()
                .filter(w -> w.getEnvironment() == World.Environment.NORMAL).findFirst().orElse(null);
        if (world == null) return null;
        int minRadius = switch (offer.tier()) {
            case "UNCOMMON" -> 160;
            case "RARE" -> 220;
            case "EPIC" -> 300;
            case "LEGENDARY" -> 400;
            case "MYTHIC" -> 500;
            default -> 120;
        };
        int maxRadius = switch (offer.tier()) {
            case "EPIC" -> 1200;
            case "LEGENDARY" -> 1600;
            case "MYTHIC" -> 1800;
            default -> 900;
        };
        Location origin = player.getWorld().getEnvironment() == World.Environment.NORMAL
                ? player.getLocation() : world.getSpawnLocation();
        for (int attempt = 0; attempt < 124; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            int radius = minRadius + random.nextInt(Math.max(1, maxRadius - minRadius + 1));
            int x = origin.getBlockX() + (int) Math.round(Math.cos(angle) * radius);
            int z = origin.getBlockZ() + (int) Math.round(Math.sin(angle) * radius);
            if (!insideBorder(world, x, z)) continue;
            int chunkX = x >> 4, chunkZ = z >> 4;
            if (!world.isChunkGenerated(chunkX, chunkZ)) {
                // In a fresh world, allow at most four new wilderness chunks to be generated.
                if (attempt < 120) continue;
                world.getChunkAt(chunkX, chunkZ);
            }
            Block surface = world.getHighestBlockAt(x, z);
            if (!surface.getType().isSolid() || surface.isLiquid()) continue;
            if (surface.getY() < world.getMinHeight() + 8 || surface.getY() > world.getMaxHeight() - 8) continue;
            Block chestBlock = surface.getRelative(0, -1, 0);
            if (!naturalGround(chestBlock.getType()) || !naturalSurface(surface.getType())) continue;
            if (chestBlock.getType().isAir() || chestBlock.getState() instanceof Chest) continue;
            if (chestBlock.getRelative(1, 0, 0).getType() == Material.CHEST
                    || chestBlock.getRelative(-1, 0, 0).getType() == Material.CHEST
                    || chestBlock.getRelative(0, 0, 1).getType() == Material.CHEST
                    || chestBlock.getRelative(0, 0, -1).getType() == Material.CHEST) continue;
            boolean clear = true;
            // The burial column must be natural terrain; avoid overwriting obvious underground builds.
            for (int y = surface.getY() - 5; y < surface.getY() && clear; y++) {
                if (!naturalGround(world.getBlockAt(x, y, z).getType())) clear = false;
            }
            for (int dx = -2; dx <= 2 && clear; dx++) for (int dz = -2; dz <= 2; dz++) {
                Block nearby = world.getBlockAt(x + dx, surface.getY(), z + dz);
                if (!naturalSurface(nearby.getType())) { clear = false; break; }
            }
            if (!clear || tooCloseToOtherTreasure(world, x, z)) continue;
            Location spawn = world.getSpawnLocation();
            if (Math.hypot(x - spawn.getX(), z - spawn.getZ()) < 96) continue;
            return chestBlock.getLocation();
        }
        return null;
    }

    static boolean insideBorder(World world, int x, int z) {
        return world.getWorldBorder().isInside(new Location(world, x + 0.5, 0, z + 0.5));
    }

    private boolean tooCloseToOtherTreasure(World world, int x, int z) {
        try (PreparedStatement query = db.prepareStatement(
                "SELECT x,z FROM dq_treasure_maps WHERE world=? AND claimed=0")) {
            query.setString(1, world.getName());
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    if (Math.hypot(x - rows.getInt(1), z - rows.getInt(2)) < 180) return true;
                }
            }
        } catch (SQLException ex) {
            plugin.getLogger().warning("Nie udało się sprawdzić odległości od innych skarbów: " + ex.getMessage());
            return true;
        }
        return false;
    }

    private boolean naturalGround(Material material) {
        return switch (material) {
            case DIRT, GRASS_BLOCK, COARSE_DIRT, ROOTED_DIRT, PODZOL, MYCELIUM, SAND, RED_SAND,
                    GRAVEL, STONE, ANDESITE, DIORITE, GRANITE, TUFF, DEEPSLATE, CLAY -> true;
            default -> false;
        };
    }

    private boolean naturalSurface(Material material) {
        return switch (material) {
            case GRASS_BLOCK, DIRT, COARSE_DIRT, ROOTED_DIRT, PODZOL, MYCELIUM, SAND, RED_SAND,
                    GRAVEL, STONE, ANDESITE, DIORITE, GRANITE, TUFF, DEEPSLATE, SNOW_BLOCK -> true;
            default -> false;
        };
    }

    @EventHandler(ignoreCancelled = true) public void onTreasureInteract(PlayerInteractEvent event) {
        if (event.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) return;
        if (event.getClickedBlock() == null || event.getAction().isLeftClick()) return;
        if (!(event.getClickedBlock().getState() instanceof Chest chest)) return;
        for (Chest part : chestParts(chest.getInventory().getHolder())) {
            if (activeTreasure(part) && !ownsTreasure(event.getPlayer(), part)) {
                event.setCancelled(true);
                say(event.getPlayer(), "Ta skrzynia należy do innego odkrywcy. Każda wyprawa ma swojego właściciela.");
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTreasureOpen(InventoryOpenEvent event) {
        for (Chest chest : chestParts(event.getInventory().getHolder())) {
            if (!activeTreasure(chest)) continue;
            if (!(event.getPlayer() instanceof Player player) || !ownsTreasure(player, chest)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTreasureOpened(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        for (Chest chest : chestParts(event.getInventory().getHolder())) {
            if (!activeTreasure(chest) || !ownsTreasure(player, chest)) continue;
            String mapId = chest.getPersistentDataContainer().get(chestIdKey, PersistentDataType.STRING);
            try (PreparedStatement discovered = db.prepareStatement(
                    "UPDATE dq_treasure_maps SET discovered=1 WHERE map_id=? AND owner_uuid=? AND claimed=0")) {
                discovered.setString(1, mapId);
                discovered.setString(2, player.getUniqueId().toString());
                if (discovered.executeUpdate() != 1) continue;
            } catch (SQLException ex) {
                plugin.getLogger().warning("Nie udało się oznaczyć znalezionej mapy: " + ex.getMessage());
                continue;
            }
            if (greetedTreasures.add(mapId)) {
                say(player, "A więc jednak! Znalazłeś ją! Niech twoje znalezisko przejdzie do legend.");
                player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.15f);
            }
        }
    }

    @EventHandler public void onTreasureBreak(BlockBreakEvent event) {
        if (!protectedBlock(event.getBlock())) return;
        event.setCancelled(true);
        say(event.getPlayer(), "Nie tak prędko! Skarby otwiera się kluczem... a tym kluczem jest twoja mapa.");
    }

    @EventHandler(ignoreCancelled = true) public void onTreasureJoin(BlockPlaceEvent event) {
        Block placed = event.getBlockPlaced();
        if (placed.getType() != Material.CHEST) return;
        for (org.bukkit.block.BlockFace face : List.of(org.bukkit.block.BlockFace.NORTH,
                org.bukkit.block.BlockFace.SOUTH, org.bukkit.block.BlockFace.EAST, org.bukkit.block.BlockFace.WEST)) {
            if (protectedBlock(placed.getRelative(face))) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler public void onTreasureClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        for (Chest chest : chestParts(event.getInventory().getHolder())) {
            if (!activeTreasure(chest) || !ownsTreasure(player, chest) || !chest.getBlockInventory().isEmpty()) continue;
            String mapId = chest.getPersistentDataContainer().get(chestIdKey, PersistentDataType.STRING);
            try (PreparedStatement update = db.prepareStatement(
                    "UPDATE dq_treasure_maps SET claimed=1 WHERE map_id=? AND owner_uuid=? AND claimed=0")) {
                update.setString(1, mapId);
                update.setString(2, player.getUniqueId().toString());
                if (update.executeUpdate() == 1) {
                    chest.getBlock().setType(Material.AIR, false);
                    greetedTreasures.remove(mapId);
                    removeMapItem(player, mapId);
                    say(player, "Skarb jest twój! A teraz... może czas na kolejną wyprawę?");
                    player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.9f, 1.3f);
                }
            } catch (SQLException ex) {
                plugin.getLogger().warning("Nie udało się oznaczyć skarbu jako odebranego: " + ex.getMessage());
            }
        }
    }

    @EventHandler public void onTreasureMove(InventoryMoveItemEvent event) {
        if (protectedInventory(event.getSource()) || protectedInventory(event.getDestination())) event.setCancelled(true);
    }

    @EventHandler public void onBlockExplosion(BlockExplodeEvent event) {
        event.blockList().removeIf(this::protectedBlock);
    }

    @EventHandler public void onEntityExplosion(EntityExplodeEvent event) {
        event.blockList().removeIf(this::protectedBlock);
    }

    static List<Chest> chestParts(InventoryHolder holder) {
        if (holder instanceof Chest chest) return List.of(chest);
        if (holder instanceof DoubleChest joined) {
            List<Chest> parts = new ArrayList<>(2);
            if (joined.getLeftSide() instanceof Chest left) parts.add(left);
            if (joined.getRightSide() instanceof Chest right) parts.add(right);
            return parts;
        }
        return List.of();
    }

    private boolean protectedBlock(Block block) {
        return block.getState() instanceof Chest chest && protectedInventory(chest.getInventory());
    }

    private boolean protectedInventory(Inventory inventory) {
        return chestParts(inventory.getHolder()).stream().anyMatch(this::activeTreasure);
    }

    private boolean ownsTreasure(Player player, Chest chest) {
        return player.getUniqueId().toString().equals(
                chest.getPersistentDataContainer().get(chestOwnerKey, PersistentDataType.STRING));
    }

    private boolean activeTreasure(Chest chest) {
        String mapId = chest.getPersistentDataContainer().get(chestIdKey, PersistentDataType.STRING);
        if (mapId == null) return false;
        try (PreparedStatement query = db.prepareStatement(
                "SELECT owner_uuid,world,x,y,z,claimed FROM dq_treasure_maps WHERE map_id=?")) {
            query.setString(1, mapId);
            try (ResultSet row = query.executeQuery()) {
                if (row.next() && row.getInt("claimed") == 0
                        && row.getString("world").equals(chest.getWorld().getName())
                        && row.getInt("x") == chest.getX() && row.getInt("y") == chest.getY() && row.getInt("z") == chest.getZ()) {
                    String owner = row.getString("owner_uuid");
                    if (!owner.equals(chest.getPersistentDataContainer().get(chestOwnerKey, PersistentDataType.STRING))) {
                        if (!writeTreasureTags(chest, mapId, owner))
                            chest.getPersistentDataContainer().remove(chestOwnerKey);
                    }
                    return true;
                }
            }
            // /dq kartograf wyczysc intentionally leaves the blocks and their loot in place.
            // A detached/completed chest must not become permanently indestructible.
            if (!writeTreasureTags(chest, mapId, null)) return true;
            greetedTreasures.remove(mapId);
            return false;
        } catch (SQLException ex) {
            plugin.getLogger().warning("Nie udało się sprawdzić ochrony skarbu: " + ex.getMessage());
            return true;
        }
    }

    private boolean writeTreasureTags(Chest holder, String expectedId, String owner) {
        // Inventory holders may carry an older BlockState snapshot. Updating that snapshot
        // can put already-taken loot back into the chest, so mutate a freshly captured state.
        if (!(holder.getBlock().getState() instanceof Chest current)) return false;
        if (!expectedId.equals(current.getPersistentDataContainer().get(chestIdKey, PersistentDataType.STRING))) return false;
        if (owner == null) {
            current.getPersistentDataContainer().remove(chestIdKey);
            current.getPersistentDataContainer().remove(chestOwnerKey);
        } else current.getPersistentDataContainer().set(chestOwnerKey, PersistentDataType.STRING, owner);
        if (!current.update(false, false)) return false;
        if (owner == null) {
            holder.getPersistentDataContainer().remove(chestIdKey);
            holder.getPersistentDataContainer().remove(chestOwnerKey);
        } else holder.getPersistentDataContainer().set(chestOwnerKey, PersistentDataType.STRING, owner);
        return true;
    }

    private void removeMapItem(Player player, String mapId) {
        for (int slot = 0; slot < player.getInventory().getSize(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (stack == null || !(stack.getItemMeta() instanceof MapMeta meta)) continue;
            if (!mapId.equals(meta.getPersistentDataContainer().get(mapIdKey, PersistentDataType.STRING))) continue;
            if (stack.getAmount() <= 1) player.getInventory().setItem(slot, null);
            else stack.setAmount(stack.getAmount() - 1);
            break;
        }
    }

    private boolean spendStars(UUID uuid, int amount) throws SQLException {
        try (PreparedStatement update = db.prepareStatement(
                "UPDATE dq_wallet SET stars=stars-? WHERE uuid=? AND stars>=?")) {
            update.setInt(1, amount); update.setString(2, uuid.toString()); update.setInt(3, amount);
            return update.executeUpdate() == 1;
        }
    }

    private boolean hasMapSpace(Player player) {
        return player.getInventory().firstEmpty() != -1;
    }

    private int count(Player player, Material material) {
        int amount = 0;
        for (ItemStack stack : player.getInventory().getStorageContents())
            if (stack != null && stack.getType() == material) amount += stack.getAmount();
        return amount;
    }

    void listPurchasedMaps(CommandSender sender) {
        String sql = "SELECT map_id, owner_uuid, world, x, y, z, tier FROM dq_treasure_maps WHERE claimed=0 AND discovered=0 ORDER BY created_at ASC";
        try (PreparedStatement query = db.prepareStatement(sql);
             ResultSet rows = query.executeQuery()) {
            List<Component> entries = new ArrayList<>();
            while (rows.next()) {
                UUID ownerId;
                try {
                    ownerId = UUID.fromString(rows.getString("owner_uuid"));
                } catch (IllegalArgumentException ex) {
                    ownerId = null;
                }
                String playerName = ownerId == null ? "Nieznany gracz" : Bukkit.getOfflinePlayer(ownerId).getName();
                if (playerName == null || playerName.isBlank()) {
                    playerName = ownerId == null ? "Nieznany gracz" : ownerId.toString().substring(0, 8);
                }
                String mapName = switch (rows.getString("tier")) {
                    case "COMMON" -> "Mapa włóczęgi";
                    case "UNCOMMON" -> "Mapa poszukiwacza";
                    case "RARE" -> "Mapa odkrywcy";
                    case "EPIC" -> "Mapa zapomniana";
                    case "LEGENDARY" -> "Mapa pradawna";
                    case "MYTHIC" -> "Mapa legendarna";
                    default -> "Nieznana mapa";
                };
                String mapId = rows.getString("map_id");
                String coordinates = rows.getInt("x") + " " + rows.getInt("y") + " " + rows.getInt("z");
                Component clickableCoordinates = Component.text(coordinates, net.kyori.adventure.text.format.NamedTextColor.WHITE)
                        .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/dq kartograf tp " + mapId))
                        .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(
                                Component.text("Kliknij, aby teleportować się do tej skrzyni", net.kyori.adventure.text.format.NamedTextColor.YELLOW)));
                Component entry = Component.text(playerName, net.kyori.adventure.text.format.NamedTextColor.YELLOW)
                        .append(Component.text(" — ", net.kyori.adventure.text.format.NamedTextColor.DARK_GRAY))
                        .append(Component.text(mapName, toAdventureColor(tierColor(rows.getString("tier")))))
                        .append(Component.text(" — " + rows.getString("world") + " ", net.kyori.adventure.text.format.NamedTextColor.GRAY))
                        .append(clickableCoordinates);
                entries.add(entry);
            }
            sender.sendMessage(ChatColor.GOLD + "━━ AKTYWNE MAPY KRZUSŁAWA (" + entries.size() + ") ━━");
            if (entries.isEmpty()) {
                sender.sendMessage(ChatColor.GRAY + "Brak aktywnych, nieodebranych map skarbów.");
                return;
            }
            for (int i = 0; i < entries.size(); i++) {
                sender.sendMessage(Component.text((i + 1) + ". ", net.kyori.adventure.text.format.NamedTextColor.DARK_GRAY).append(entries.get(i)));
            }
        } catch (SQLException ex) {
            plugin.getLogger().warning("Nie udało się wyświetlić listy map kartografa: " + ex.getMessage());
            sender.sendMessage(ChatColor.RED + "Nie udało się pobrać listy map skarbów z bazy danych.");
        }
    }

    private net.kyori.adventure.text.format.NamedTextColor toAdventureColor(ChatColor color) {
        return switch (color) {
            case DARK_GREEN -> net.kyori.adventure.text.format.NamedTextColor.DARK_GREEN;
            case GREEN -> net.kyori.adventure.text.format.NamedTextColor.GREEN;
            case DARK_AQUA -> net.kyori.adventure.text.format.NamedTextColor.DARK_AQUA;
            case AQUA -> net.kyori.adventure.text.format.NamedTextColor.AQUA;
            case DARK_PURPLE -> net.kyori.adventure.text.format.NamedTextColor.DARK_PURPLE;
            case LIGHT_PURPLE -> net.kyori.adventure.text.format.NamedTextColor.LIGHT_PURPLE;
            case GOLD -> net.kyori.adventure.text.format.NamedTextColor.GOLD;
            default -> net.kyori.adventure.text.format.NamedTextColor.YELLOW;
        };
    }

    void teleportToTreasure(Player player, String mapId) {
        try (PreparedStatement query = db.prepareStatement(
                "SELECT world,x,y,z FROM dq_treasure_maps WHERE map_id=? AND claimed=0 AND discovered=0")) {
            query.setString(1, mapId);
            try (ResultSet row = query.executeQuery()) {
                if (!row.next()) {
                    player.sendMessage(ChatColor.RED + "Ta mapa nie znajduje się już na aktywnej liście.");
                    return;
                }
                World world = Bukkit.getWorld(row.getString("world"));
                if (world == null) {
                    player.sendMessage(ChatColor.RED + "Świat tej skrzyni nie jest aktualnie dostępny.");
                    return;
                }
                int x = row.getInt("x"), y = row.getInt("y"), z = row.getInt("z");
                Location target = new Location(world, x + 0.5, y + 2.0, z + 0.5);
                world.getChunkAt(target).load();
                target.setY(Math.max(y + 2.0, world.getHighestBlockYAt(x, z) + 1.0));
                if (!world.getWorldBorder().isInside(target) || !player.teleport(target)) {
                    player.sendMessage(ChatColor.RED + "Teleportacja do tej skrzyni jest obecnie niemożliwa.");
                    return;
                }
                player.sendMessage(ChatColor.GREEN + "Teleportowano do skrzyni: "
                        + ChatColor.YELLOW + world.getName() + " " + x + " " + y + " " + z);
            }
        } catch (SQLException ex) {
            plugin.getLogger().warning("Nie udało się teleportować do mapy kartografa: " + ex.getMessage());
            player.sendMessage(ChatColor.RED + "Nie udało się odczytać lokalizacji tej skrzyni.");
        }
    }

    int clearActiveMaps() throws SQLException {
        try (PreparedStatement delete = db.prepareStatement(
                "DELETE FROM dq_treasure_maps WHERE claimed=0")) {
            int removed = delete.executeUpdate();
            greetedTreasures.clear();
            return removed;
        }
    }

    void renameNpc(String name, java.util.function.Consumer<String> reply) {
        if (!npcFile.exists()) { reply.accept(ChatColor.RED + "Krzusław nie został jeszcze postawiony."); return; }
        org.bukkit.configuration.file.YamlConfiguration yaml = readNpc();
        if (yaml == null || !loadSavedNpcChunk(yaml)) {
            reply.accept(ChatColor.RED + "Nie można odczytać lokalizacji Krzusława.");
            return;
        }
        Entity entity = null;
        try { entity = Bukkit.getEntity(UUID.fromString(yaml.getString("uuid", ""))); }
        catch (Exception ignored) { }
        if (!(entity instanceof Villager villager) || !villager.isValid()
                || !villager.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) {
            reply.accept(ChatColor.RED + "Nie znaleziono Krzusława. Spróbuj ponownie po jego odtworzeniu.");
            return;
        }
        yaml.set("name", name);
        if (!saveNpc(yaml)) { reply.accept(ChatColor.RED + "Nie zapisano nowej nazwy Krzusława."); return; }
        configure(villager, name);
        reply.accept(ChatColor.GREEN + "Zmieniono nazwę kartografa na: " + color(name));
    }

    boolean removeNpc() {
        org.bukkit.configuration.file.YamlConfiguration yaml = readNpc();
        if (yaml == null || !loadSavedNpcChunk(yaml)) return false;
        try { java.nio.file.Files.deleteIfExists(npcFile.toPath()); }
        catch (java.io.IOException ex) {
            plugin.getLogger().warning("Nie usunięto pliku Krzusława: " + ex.getMessage());
            return false;
        }
        removeNpcEntitiesExcept(null);
        return true;
    }

    private void removeNpcEntitiesExcept(UUID keep) {
        for (World world : Bukkit.getWorlds())
            for (Entity entity : world.getEntities())
                if (entity instanceof Villager && !entity.getUniqueId().equals(keep)
                        && entity.getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) entity.remove();
        nearbyPlayers.clear();
    }

    private boolean loadSavedNpcChunk(org.bukkit.configuration.file.YamlConfiguration yaml) {
        if (!yaml.contains("world")) return !npcFile.exists();
        World world = Bukkit.getWorld(yaml.getString("world", ""));
        if (world == null || !yaml.contains("x") || !yaml.contains("y") || !yaml.contains("z")) return false;
        return world.getChunkAt(npcLocation(yaml, world)).load();
    }

    void teleport(Player player) {
        if (!npcFile.exists()) { player.sendMessage(ChatColor.RED + "Krzusław nie został jeszcze postawiony."); return; }
        org.bukkit.configuration.file.YamlConfiguration yaml = readNpc();
        if (yaml == null) { player.sendMessage(ChatColor.RED + "Nie można odczytać lokalizacji Krzusława."); return; }
        World world = Bukkit.getWorld(yaml.getString("world", ""));
        if (world == null || !yaml.contains("x")) { player.sendMessage(ChatColor.RED + "Nie zapisano lokalizacji Krzusława."); return; }
        Location location = npcLocation(yaml, world);
        world.getChunkAt(location).load();
        if (!player.teleport(location)) player.sendMessage(ChatColor.RED + "Teleportacja do Krzusława została anulowana.");
    }

    @EventHandler public void onNpcMount(EntityMountEvent event) {
        boolean npcPassenger = event.getEntity().getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE);
        if (!npcPassenger && !event.getMount().getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) return;
        event.setCancelled(true);
        if (npcPassenger && event.getEntity().isInsideVehicle()) event.getEntity().leaveVehicle();
    }

    @EventHandler public void onNpcDamage(EntityDamageEvent event) {
        if (!event.getEntity().getPersistentDataContainer().has(npcKey, PersistentDataType.BYTE)) return;
        event.setCancelled(true);
        if (event instanceof EntityDamageByEntityEvent hit && hit.getDamager() instanceof Player player) {
            long now = System.currentTimeMillis();
            if (now - lastWarning.getOrDefault(player.getUniqueId(), 0L) >= 2500L) {
                lastWarning.put(player.getUniqueId(), now);
                String[] lines = {
                        "Hej! Te ręce służą do kopania skarbów, nie do okładania kartografów!",
                        "Ostrożnie z tymi pięściami! Mapa może się zgnieść, a ja razem z nią.",
                        "Jeśli szukasz przygód, mam mapy. Jeśli szukasz guza, właśnie go znalazłeś.",
                        "Za moich czasów podróżnicy okazywali kartografom nieco więcej szacunku!"
                };
                say(player, lines[random.nextInt(lines.length)]);
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.65f, 0.85f);
            }
        }
    }

    @EventHandler public void onQuit(org.bukkit.event.player.PlayerQuitEvent event) {
        nearbyPlayers.remove(event.getPlayer().getUniqueId());
        lastAmbient.remove(event.getPlayer().getUniqueId());
        lastWarning.remove(event.getPlayer().getUniqueId());
    }

    private Location npcLocation(org.bukkit.configuration.file.YamlConfiguration yaml, World world) {
        return new Location(world, yaml.getDouble("x"), yaml.getDouble("y"), yaml.getDouble("z"),
                (float) yaml.getDouble("yaw"), (float) yaml.getDouble("pitch"));
    }

    private org.bukkit.configuration.file.YamlConfiguration readNpc() {
        return NpcStateFiles.load(npcFile, plugin.getLogger());
    }

    private boolean saveNpc(org.bukkit.configuration.file.YamlConfiguration yaml) {
        return NpcStateFiles.save(yaml, npcFile, plugin.getLogger());
    }

    private ItemStack item(Material material, String name, List<String> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        meta.setDisplayName(name);
        meta.setLore(lore);
        stack.setItemMeta(meta);
        return stack;
    }

    private ChatColor tierColor(String tier) {
        return switch (tier) {
            case "UNCOMMON" -> ChatColor.GREEN;
            case "RARE" -> ChatColor.AQUA;
            case "EPIC" -> ChatColor.LIGHT_PURPLE;
            case "LEGENDARY" -> ChatColor.GOLD;
            case "MYTHIC" -> ChatColor.DARK_PURPLE;
            default -> ChatColor.WHITE;
        };
    }

    private String pretty(Material material) {
        StringJoiner joiner = new StringJoiner(" ");
        for (String part : material.name().toLowerCase(Locale.ROOT).split("_"))
            joiner.add(Character.toUpperCase(part.charAt(0)) + part.substring(1));
        return joiner.toString();
    }

    private String color(String value) {
        return ChatColor.translateAlternateColorCodes('&', value == null ? "" : value);
    }
}
