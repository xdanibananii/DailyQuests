package pl.dailyquests;

import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.block.ShulkerBox;
import org.bukkit.NamespacedKey;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Path;
import java.sql.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.*;

public final class CrateSystem implements Listener {
    private static final String TITLE = ChatColor.DARK_GRAY + "Skrzynka DailyQuests";
    private static final int BASIC_COST = 10;
    private static final int PREMIUM_COST = 20;
    private final JavaPlugin plugin;
    private final Connection db;
    private final Random random = new Random();
    private final Map<UUID, BukkitTask> opening = new HashMap<>();
    private CratePurchaseStore purchases;
    private List<Reward> rewardCache;

    static final class Reward {
        Material material;
        int amount, weight;
        String tier, name;
        List<String> lore;
        Map<String,Integer> enchants;
        Map<String,Integer> contents = new LinkedHashMap<>();
    }

    public CrateSystem(DailyQuestsPlugin plugin) {
        this.plugin = plugin;
        File rewardsFile = new File(plugin.getDataFolder(), "rewards.yml");
        boolean hadExistingRewards = rewardsFile.exists();
        if (!hadExistingRewards) plugin.saveResource("rewards.yml", false);
        if (hadExistingRewards) migratePristineDefaultRewards(rewardsFile);
        balanceExistingRewards();
        fixExistingRewardLanguage();
        this.db = plugin.database();
        try (Statement st = db.createStatement()) {
            st.executeUpdate("CREATE TABLE IF NOT EXISTS dq_wallet (uuid TEXT PRIMARY KEY, stars INTEGER NOT NULL DEFAULT 0)");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS dq_crate_stats (uuid TEXT PRIMARY KEY, opened INTEGER NOT NULL DEFAULT 0, legendary INTEGER NOT NULL DEFAULT 0)");
            purchases = new CratePurchaseStore(db, plugin.getLogger());
        } catch (SQLException ex) {
            plugin.getLogger().severe("Nie można uruchomić systemu skrzynek: " + ex.getMessage());
        }
    }


    private void fixExistingRewardLanguage() {
        File marker = new File(plugin.getDataFolder(), "crate-language-v1.done");
        if (marker.exists()) return;
        File file = new File(plugin.getDataFolder(), "rewards.yml");
        try {
            YamlConfiguration yaml = readRewardsFile(file);
            if (yaml.getMapList("rewards").isEmpty()) return;
            int changed = repairRewardLanguage(yaml);
            if (changed > 0) saveRewardsFile(yaml, file);
            marker.createNewFile();
            if (changed > 0) plugin.getLogger().info("Poprawiono nazwy i opisy nagród w rewards.yml (" + changed + " zmian).");
        } catch (IOException | InvalidConfigurationException ex) {
            plugin.getLogger().warning("Nie udało się poprawić języka nagród w rewards.yml: " + ex.getMessage());
        }
    }

    static int repairRewardLanguage(YamlConfiguration yaml) {
        Object raw = yaml.get("rewards");
        if (!(raw instanceof List<?> list) || list.stream().anyMatch(row -> !(row instanceof Map<?, ?>))) return 0;
        List<Map<String, Object>> rows = copyRewardRows(yaml);
        int changed = 0;
        for (Map<String, Object> row : rows) {
            String material = String.valueOf(row.getOrDefault("material", ""));
            int amount;
            try { amount = Integer.parseInt(String.valueOf(row.getOrDefault("amount", 1))); }
            catch (NumberFormatException ex) { continue; }
            String name = ChatColor.stripColor(ChatColor.translateAlternateColorCodes('&',
                    String.valueOf(row.getOrDefault("name", ""))));
            if ("GOLDEN_APPLE".equalsIgnoreCase(material) && amount == 1 && "Złote jabłka".equalsIgnoreCase(name)) {
                row.put("name", "&7Złote jabłko");
                changed++;
            }
            if ("DIAMOND".equalsIgnoreCase(material) && amount == 2 && row.get("lore") instanceof List<?> original) {
                List<Object> lore = new ArrayList<>(original);
                for (int line = 0; line < lore.size(); line++) {
                    String text = String.valueOf(lore.get(line));
                    String corrected = text.equalsIgnoreCase("&7Trzy błyszczące diamenty") ? "&7Dwa błyszczące diamenty"
                            : text.equalsIgnoreCase("&7Trzy diamenty") ? "&7Dwa diamenty" : text;
                    if (!text.equals(corrected)) { lore.set(line, corrected); changed++; }
                }
                row.put("lore", lore);
            }
        }
        if (changed > 0) yaml.set("rewards", rows);
        return changed;
    }

    private static List<Map<String, Object>> copyRewardRows(YamlConfiguration yaml) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<?, ?> row : yaml.getMapList("rewards")) {
            Map<String, Object> copy = new LinkedHashMap<>();
            row.forEach((key, value) -> copy.put(String.valueOf(key), value));
            rows.add(copy);
        }
        return rows;
    }

    static YamlConfiguration readRewardsFile(File file) throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.load(file);
        return yaml;
    }

    private static void saveRewardsFile(YamlConfiguration yaml, File file) throws IOException {
        Path temporary = Files.createTempFile(file.toPath().getParent(), "rewards-", ".tmp");
        try {
            yaml.save(temporary.toFile());
            try { Files.move(temporary, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException ex) { Files.move(temporary, file.toPath(), StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temporary); }
    }

    private void migratePristineDefaultRewards(File file) {
        File marker = new File(plugin.getDataFolder(), "crate-reward-balance-v2.done");
        if (marker.exists()) return;
        try {
            byte[] bytes = Files.readAllBytes(file.toPath());
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            digest.update(("blob " + bytes.length + "\0").getBytes(StandardCharsets.UTF_8));
            String blobSha = HexFormat.of().formatHex(digest.digest(bytes));
            // Aktualizujemy wyłącznie nietknięty, domyślny plik z poprzedniej wersji.
            // Każdy plik zmodyfikowany przez administratora zostaje bez zmian.
            if ("c466ce65966b7fd31c12811d8cce407281142bfb".equals(blobSha)) {
                File backup = new File(plugin.getDataFolder(), "rewards.yml.pre-balance-v2.bak");
                if (!backup.exists()) Files.copy(file.toPath(), backup.toPath());
                try (java.io.InputStream defaults = plugin.getResource("rewards.yml")) {
                    if (defaults == null) throw new IOException("Brak domyślnego rewards.yml w pluginie");
                    YamlConfiguration replacement = new YamlConfiguration();
                    replacement.load(new java.io.InputStreamReader(defaults, StandardCharsets.UTF_8));
                    saveRewardsFile(replacement, file);
                }
                plugin.getLogger().info("Zaktualizowano domyślną pulę nagród skrzynek. Kopia poprzedniego pliku: "
                        + backup.getName());
            }
            marker.createNewFile();
        } catch (Exception ex) {
            plugin.getLogger().warning("Nie udało się bezpiecznie zmigrować domyślnej puli nagród: " + ex.getMessage());
        }
    }

    private void balanceExistingRewards() {
        File file = new File(plugin.getDataFolder(), "rewards.yml");
        File marker = new File(plugin.getDataFolder(), "crate-odds-v7.done");
        if (marker.exists()) return;
        try {
            YamlConfiguration yaml = readRewardsFile(file);
            if (yaml.getMapList("rewards").isEmpty()) {
                plugin.getLogger().severe("Nieprawidłowa lub pusta lista rewards w rewards.yml. Zachowano plik; skrzynie nie pobiorą opłaty.");
                return;
            }
            // Only a byte-for-byte known default is eligible for a probability migration.
            if (isCurrentDefaultRewards(file)) {
                rebalanceDefaultWeights(yaml);
                saveRewardsFile(yaml, file);
            }
            marker.createNewFile();
        } catch (IOException | InvalidConfigurationException ex) {
            plugin.getLogger().severe("Nie można odczytać rewards.yml. Zachowano plik bez podmiany: " + ex.getMessage());
        }
    }

    static void rebalanceDefaultWeights(YamlConfiguration yaml) {
        Map<String, Integer> totals = Map.of("COMMON", 6000, "UNCOMMON", 2500, "RARE", 1000, "EPIC", 400, "LEGENDARY", 100);
        Map<String, Integer> counts = new HashMap<>();
        Map<String, Integer> indexes = new HashMap<>();
        List<Map<String, Object>> rows = copyRewardRows(yaml);
        for (Map<String, Object> row : rows) counts.merge(String.valueOf(row.getOrDefault("tier", "COMMON")).toUpperCase(Locale.ROOT), 1, Integer::sum);
        for (Map<String, Object> row : rows) {
            String tier = String.valueOf(row.getOrDefault("tier", "COMMON")).toUpperCase(Locale.ROOT);
            if (!totals.containsKey(tier)) throw new IllegalArgumentException("Nieznana rzadkość: " + tier);
            int count = counts.get(tier);
            int index = indexes.merge(tier, 1, Integer::sum) - 1;
            int target = totals.get(tier);
            row.put("weight", target / count + (index < target % count ? 1 : 0));
        }
        yaml.set("rewards", rows);
    }

    private boolean isCurrentDefaultRewards(File file) {
        try {
            byte[] bytes = Files.readAllBytes(file.toPath());
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            digest.update(("blob " + bytes.length + "\0").getBytes(StandardCharsets.UTF_8));
            String blobSha = HexFormat.of().formatHex(digest.digest(bytes));
            return "e7662b871c6bb10c5dd7f2b12ae2c546fbc56232".equals(blobSha);
        } catch (Exception ex) {
            plugin.getLogger().warning("Nie udało się zweryfikować domyślnego rewards.yml: " + ex.getMessage());
            return false;
        }
    }

    public void close() {
        // Paid outcomes are already in SQLite; never reroll or refund a revealed reward on disconnect.
        opening.values().forEach(BukkitTask::cancel);
        opening.clear();
    }

    @EventHandler public void onQuit(PlayerQuitEvent event) {
        BukkitTask task = opening.remove(event.getPlayer().getUniqueId());
        if (task != null) task.cancel();
    }

    @EventHandler public void onJoin(PlayerJoinEvent event) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (event.getPlayer().isOnline()) deliverPending(event.getPlayer());
        }, 1L);
    }

    public boolean reloadRewards() {
        rewardCache = null;
        return !loadRewards().isEmpty();
    }

    public int getStars(UUID uuid) {
        if (db == null) return 0;
        try (PreparedStatement q = db.prepareStatement("SELECT stars FROM dq_wallet WHERE uuid=?")) {
            q.setString(1, uuid.toString());
            try (ResultSet r = q.executeQuery()) { return r.next() ? (int) Math.max(0L, Math.min(Integer.MAX_VALUE, r.getLong(1))) : 0; }
        } catch (SQLException ex) {
            plugin.getLogger().warning("Błąd odczytu gwiazdek: " + ex.getMessage());
            return 0;
        }
    }

    public void awardStars(Player player, int amount) {
        if (!creditStars(player.getUniqueId(), amount)) return;
        player.sendMessage(ChatColor.GOLD + "★ " + ChatColor.YELLOW + "+" + amount
                + " gwiazdek! " + ChatColor.GRAY + "Saldo: " + ChatColor.WHITE + getStars(player.getUniqueId()) + " ★");
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.4f);
    }

    boolean creditStars(UUID player, int amount) {
        if (db == null || amount <= 0) return false;
        try (PreparedStatement st = db.prepareStatement(
                "INSERT INTO dq_wallet(uuid,stars) VALUES(?,?) ON CONFLICT(uuid) DO UPDATE SET stars=MIN(2147483647,stars+excluded.stars)")) {
            st.setString(1, player.toString());
            st.setInt(2, amount);
            return st.executeUpdate() == 1;
        } catch (SQLException ex) {
            plugin.getLogger().warning("Błąd przyznawania gwiazdek: " + ex.getMessage());
            return false;
        }
    }

    public boolean modifyStars(UUID uuid, String operation, int amount) {
        if (db == null || amount < 0) return false;
        try {
            if ("dodaj".equals(operation)) {
                try (PreparedStatement st = db.prepareStatement(
                        "INSERT INTO dq_wallet(uuid,stars) VALUES(?,?) ON CONFLICT(uuid) DO UPDATE SET stars=MIN(2147483647, stars+excluded.stars)")) {
                    st.setString(1, uuid.toString());
                    st.setInt(2, amount);
                    return st.executeUpdate() > 0;
                }
            }
            if ("usun".equals(operation)) {
                try (PreparedStatement st = db.prepareStatement(
                        "INSERT INTO dq_wallet(uuid,stars) VALUES(?,0) ON CONFLICT(uuid) DO UPDATE SET stars=MAX(0,stars-?)")) {
                    st.setString(1, uuid.toString());
                    st.setInt(2, amount);
                    return st.executeUpdate() > 0;
                }
            }
            if ("ustaw".equals(operation)) {
                try (PreparedStatement st = db.prepareStatement(
                        "INSERT INTO dq_wallet(uuid,stars) VALUES(?,?) ON CONFLICT(uuid) DO UPDATE SET stars=excluded.stars")) {
                    st.setString(1, uuid.toString());
                    st.setInt(2, amount);
                    return st.executeUpdate() > 0;
                }
            }
        } catch (SQLException ex) {
            plugin.getLogger().warning("Błąd modyfikacji gwiazdek: " + ex.getMessage());
        }
        return false;
    }

    public void showBalance(Player player) {
        player.sendMessage(ChatColor.GOLD + "★ Twoje saldo: " + ChatColor.YELLOW + getStars(player.getUniqueId()) + " gwiazdek");
        player.sendMessage(ChatColor.GRAY + "Ukończ wszystkie 5 zadań dziennych, aby otrzymać kolejne 5.");
        player.sendMessage(ChatColor.GREEN + "Skrzynia zwykła: " + ChatColor.YELLOW + "10 ★"
                + ChatColor.GRAY + " | Skrzynia premium: " + ChatColor.LIGHT_PURPLE + "20 ★");
    }

    private static final class CrateMenu implements InventoryHolder {
        final UUID owner;
        final boolean rolling;
        Inventory inventory;
        CrateMenu(UUID owner, boolean rolling) { this.owner = owner; this.rolling = rolling; }
        @Override public Inventory getInventory() { return inventory; }
    }

    private Inventory createMenu(Player player, boolean rolling) {
        CrateMenu menu = new CrateMenu(player.getUniqueId(), rolling);
        menu.inventory = Bukkit.createInventory(menu, rolling ? 54 : 27, TITLE);
        return menu.inventory;
    }

    public void open(Player player) {
        if (purchases == null) {
            player.sendMessage(ChatColor.RED + "System skrzynek jest chwilowo niedostępny.");
            return;
        }
        if (opening.containsKey(player.getUniqueId())) {
            player.sendMessage(ChatColor.YELLOW + "Losowanie już trwa. Nagroda zostanie zachowana również po wylogowaniu.");
            return;
        }
        deliverPending(player);
        Inventory inv = createMenu(player, false);
        ItemStack dark = item(Material.PURPLE_STAINED_GLASS_PANE, " ", List.of());
        ItemStack gold = item(Material.YELLOW_STAINED_GLASS_PANE, " ", List.of());
        ItemStack green = item(Material.LIME_STAINED_GLASS_PANE, " ", List.of());
        ItemStack purple = item(Material.MAGENTA_STAINED_GLASS_PANE, " ", List.of());
        for (int slot = 0; slot < 27; slot++) inv.setItem(slot, dark);
        for (int slot : new int[]{0, 8, 18, 26}) inv.setItem(slot, gold);
        for (int slot : new int[]{10, 12, 14, 16}) inv.setItem(slot, slot < 13 ? green : purple);
        inv.setItem(4, item(Material.NETHER_STAR, ChatColor.GOLD + "✦  SKARBIEC DAILYQUESTS  ✦",
                List.of(ChatColor.GRAY + "Wybierz skrzynię i sprawdź jej szanse.",
                        ChatColor.DARK_GRAY + "━━━━━━━━━━━━━━━━━━━━",
                        ChatColor.YELLOW + "Twoje saldo: " + getStars(player.getUniqueId()) + " ★",
                        ChatColor.DARK_GRAY + "Niech fortuna ci sprzyja!")));
        inv.setItem(11, item(Material.CHEST, ChatColor.GREEN + "✦ SKRZYNIA ZWYKŁA ✦",
                crateLore(true)));
        inv.setItem(15, item(Material.ENDER_CHEST, ChatColor.LIGHT_PURPLE + "✧ SKRZYNIA PREMIUM ✧",
                crateLore(false)));
        inv.setItem(22, item(Material.SUNFLOWER, ChatColor.YELLOW + "✦ TWOJE GWIAZDKI ✦",
                List.of(ChatColor.GOLD + "" + getStars(player.getUniqueId()) + " ★",
                        ChatColor.GRAY + "Zdobywaj je za codzienne zadania.",
                        ChatColor.DARK_GRAY + "Każda gwiazdka przybliża cię do nagrody.")));
        player.openInventory(inv);
        player.playSound(player.getLocation(), Sound.BLOCK_CHEST_OPEN, 0.7f, 1.1f);
    }

    @EventHandler public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof CrateMenu menu)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || !menu.owner.equals(player.getUniqueId())) return;
        if (menu.rolling || opening.containsKey(player.getUniqueId())) return;
        int slot = event.getRawSlot();
        if (slot != 11 && slot != 15) return;
        if (purchases == null) return;
        try {
            if (purchases.find(player.getUniqueId()) != null) { deliverPending(player); return; }
            boolean basic = slot == 11;
            int cost = basic ? BASIC_COST : PREMIUM_COST;
            List<Reward> availableRewards = rewardsForCrate(basic);
            if (availableRewards.isEmpty()) {
                player.sendMessage(ChatColor.RED + "Pula nagród jest chwilowo niedostępna.");
                return;
            }
            // Capacity must not reveal/reject an unpaid random outcome: that permits free targeted rerolls.
            if (!canFitEveryReward(availableRewards, reward -> canFitReward(player, reward))) {
                player.sendMessage(ChatColor.RED + "Zwolnij miejsce na każdą z możliwych nagród, aby rozpocząć losowanie.");
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.7f);
                return;
            }
            Reward selectedReward = choose(availableRewards);
            if (!purchases.reserve(player.getUniqueId(), cost, serializeReward(selectedReward))) {
                player.sendMessage(ChatColor.RED + "Nie masz wystarczająco gwiazdek! Potrzebujesz " + cost + " ★.");
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.7f);
                open(player);
                return;
            }
            beginOpening(player, basic, selectedReward, availableRewards);
        } catch (SQLException | RuntimeException ex) {
            plugin.getLogger().warning("Nie udało się rozpocząć losowania skrzyni: " + ex.getMessage());
            player.sendMessage(ChatColor.RED + "Losowanie jest chwilowo niedostępne. Opłacona nagroda pozostaje zapisana do odbioru.");
            deliverPending(player);
        }
    }

    static <T> boolean canFitEveryReward(List<T> rewards, java.util.function.Predicate<T> canFit) {
        return !rewards.isEmpty() && rewards.stream().allMatch(canFit);
    }

    @EventHandler public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof CrateMenu) event.setCancelled(true);
    }

    private List<Reward> rewardsForCrate(boolean basic) {
        return rewardsForCrate(loadRewards(), basic);
    }

    static List<Reward> rewardsForCrate(List<Reward> rewards, boolean basic) {
        if (!basic) return rewards;
        List<Reward> basicRewards = new ArrayList<>();
        for (Reward original : rewards) {
            if (!original.tier.equals("COMMON") && !original.tier.equals("UNCOMMON")) continue;
            // Tańsza skrzynia ma mniejsze ilości i nie zawiera muszli shulkera.
            if (original.material == Material.SHULKER_SHELL) continue;
            Reward reduced = new Reward();
            reduced.material = original.material;
            reduced.amount = (int) Math.max(1L, (original.amount + 1L) / 2L);
            reduced.weight = original.weight;
            reduced.tier = original.tier;
            reduced.name = original.name;
            reduced.lore = original.lore;
            reduced.enchants = original.enchants;
            reduced.contents = new LinkedHashMap<>(original.contents);
            basicRewards.add(reduced);
        }
        return basicRewards;
    }

    private List<String> crateLore(boolean basic) {
        List<Reward> pool = rewardsForCrate(basic);
        List<String> lore = new ArrayList<>();
        lore.add(ChatColor.GRAY + (basic ? "Podstawowe nagrody, mniejsze ilości." : "Pełna pula nagród i wszystkie rzadkości."));
        lore.add(ChatColor.DARK_GRAY + "──────── SZANSE ────────");
        String[] tiers = basic ? new String[]{"COMMON", "UNCOMMON"}
                : new String[]{"COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY"};
        for (String tier : tiers) {
            ChatColor color = tierColor(tier);
            lore.add(color + "● " + tier + ChatColor.GRAY + " — " + color + chanceForTier(pool, tier) + "%");
        }
        if (basic) {
            lore.add(ChatColor.DARK_GRAY + "Pozostałe rzadkości niedostępne.");
        }
        lore.add(ChatColor.YELLOW + "Koszt: " + (basic ? BASIC_COST : PREMIUM_COST) + " ★");
        lore.add(ChatColor.GREEN + "Kliknij, aby otworzyć.");
        return lore;
    }

    private boolean canFitReward(Player player, Reward reward) {
        Inventory simulation = Bukkit.createInventory(null, 36);
        ItemStack[] contents = player.getInventory().getStorageContents();
        for (int slot = 0; slot < Math.min(contents.length, simulation.getSize()); slot++) {
            ItemStack item = contents[slot];
            if (item != null && !item.getType().isAir()) simulation.setItem(slot, item.clone());
        }
        Map<Integer, ItemStack> overflow = simulation.addItem(rewardItem(reward, false));
        return overflow.isEmpty();
    }

    private void beginOpening(Player player, boolean basic, Reward won, List<Reward> rewards) {
        // CS-style roulette: a strip of rewards moves from right to left.
        // The winning reward is fixed before the animation and stops under the center marker.
        final int winnerIndex = 48;
        final int finalOffset = winnerIndex - 4;
        List<Reward> strip = new ArrayList<>();
        for (int i = 0; i <= winnerIndex + 4; i++) strip.add(choose(rewards));
        strip.set(winnerIndex, won);

        Inventory inv = createMenu(player, true);
        player.openInventory(inv);
        player.sendMessage(ChatColor.LIGHT_PURPLE + "★ " + (basic ? "Skrzynia zwykła" : "Skrzynia premium") + " ruszyła! Obserwuj środek...");
        player.playSound(player.getLocation(), Sound.BLOCK_CHEST_OPEN, 1f, 0.8f);

        ItemStack frame = item(Material.PURPLE_STAINED_GLASS_PANE, " ", List.of());
        ItemStack trim = item(Material.YELLOW_STAINED_GLASS_PANE, " ", List.of());
        ItemStack marker = item(Material.GOLD_BLOCK,
                ChatColor.GOLD + "▼  WYGRANA  ▼", List.of(ChatColor.YELLOW + "Nagroda zatrzyma się tutaj"));
        for (int slot = 0; slot < 54; slot++) {
            int row = slot / 9;
            if (row != 2) inv.setItem(slot, frame);
        }
        for (int slot = 0; slot < 9; slot++) {
            inv.setItem(slot, trim);
            inv.setItem(45 + slot, trim);
        }
        inv.setItem(4, item(Material.NETHER_STAR, ChatColor.GOLD + "✦  SKARBIEC DAILYQUESTS  ✦",
                List.of(ChatColor.GRAY + "Losowanie nagrody...",
                        ChatColor.DARK_GRAY + "Patrz na środkowe pole!")));
        inv.setItem(13, marker);
        inv.setItem(31, marker);
        inv.setItem(40, item(Material.AMETHYST_SHARD, ChatColor.LIGHT_PURPLE + "SZCZĘŚCIE SPRZYJA ODWAŻNYM",
                List.of(ChatColor.GRAY + "Nagroda zostanie dodana do ekwipunku.")));
        inv.setItem(49, item(Material.CHEST, ChatColor.GOLD + "OTWIERANIE SKRZYNI",
                List.of(ChatColor.GRAY + "Chwila napięcia...", ChatColor.YELLOW + "Powodzenia!")));

        BukkitTask task = new BukkitRunnable() {
            int offset = 0;
            int ticksUntilMove = 0;

            @Override public void run() {
                try { advance(); }
                catch (RuntimeException ex) {
                    cancel();
                    opening.remove(player.getUniqueId());
                    plugin.getLogger().warning("Przerwano animację skrzyni; wygrana pozostaje zapisana: " + ex.getMessage());
                    if (player.isOnline()) deliverPending(player);
                }
            }

            private void advance() {
                if (!player.isOnline()) {
                    cancel();
                    opening.remove(player.getUniqueId());
                    return;
                }
                if (ticksUntilMove > 0) {
                    ticksUntilMove--;
                    return;
                }

                for (int column = 0; column < 9; column++) {
                    Reward shown = strip.get(offset + column);
                    inv.setItem(18 + column, rewardItem(shown, true));
                }
                offset++;
                int remaining = finalOffset - offset;
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.55f,
                        Math.min(1.8f, 0.65f + offset * 0.018f));

                if (offset >= finalOffset + 1) {
                    cancel();
                    opening.remove(player.getUniqueId());
                    inv.setItem(22, rewardItem(won, false));
                    player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 1.6f);
                    if (deliverPending(player)) {
                        Bukkit.getScheduler().runTaskLater(plugin, () -> {
                            if (player.isOnline() && player.getOpenInventory().getTopInventory() == inv
                                    && !opening.containsKey(player.getUniqueId())) open(player);
                        }, 50L);
                    }
                    return;
                }

                // Fast start, then increasingly long pauses for a satisfying stop.
                ticksUntilMove = remaining > 25 ? 0 : remaining > 15 ? 1
                        : remaining > 9 ? 2 : remaining > 5 ? 3 : remaining > 2 ? 5 : 8;
            }
        }.runTaskTimer(plugin, 1L, 1L);
        opening.put(player.getUniqueId(), task);
    }

    private List<Reward> loadRewards() {
        if (rewardCache != null) return rewardCache;
        File file = new File(plugin.getDataFolder(), "rewards.yml");
        List<Reward> result = new ArrayList<>();
        try {
            YamlConfiguration yaml = readRewardsFile(file);
            List<Map<?, ?>> rows = yaml.getMapList("rewards");
            Object raw = yaml.get("rewards");
            if (!(raw instanceof List<?> list) || list.size() != rows.size() || rows.isEmpty())
                throw new IllegalArgumentException("brak poprawnej listy rewards");
            int rowNumber = 0;
            for (Map<?, ?> row : rows) {
                rowNumber++;
                try {
                    Reward reward = parseReward(row);
                    rewardItem(reward, false); // Validate custom enchants and complete shulker contents before charging.
                    result.add(reward);
                } catch (RuntimeException ex) {
                    throw new IllegalArgumentException("wpis #" + rowNumber + ": " + ex.getMessage(), ex);
                }
            }
            plugin.getLogger().info("Wczytano " + result.size() + " poprawnych pozycji nagród do skrzynki.");
        } catch (IOException | InvalidConfigurationException | RuntimeException ex) {
            // Never replace an administrator's file, silently delete invalid rows or alter relative odds.
            result.clear();
            plugin.getLogger().severe("Nieprawidłowy rewards.yml; plik zachowano, gwiazdki nie zostaną pobrane: " + ex.getMessage());
        }
        rewardCache = List.copyOf(result);
        return rewardCache;
    }

    private Reward parseReward(Map<?, ?> row) {
        Reward reward = new Reward();
        Object materialValue = row.get("material");
        if (materialValue == null) throw new IllegalArgumentException("brak material");
        reward.material = Material.matchMaterial(String.valueOf(materialValue).trim());
        if (reward.material == null || !reward.material.isItem()) throw new IllegalArgumentException("nieprawidłowy material: " + materialValue);
        reward.amount = Integer.parseInt(String.valueOf(value(row, "amount", 1)));
        reward.weight = Integer.parseInt(String.valueOf(value(row, "weight", 1)));
        if (reward.amount <= 0 || reward.weight <= 0) throw new IllegalArgumentException("amount i weight muszą być większe od zera");
        reward.tier = String.valueOf(value(row, "tier", "COMMON")).toUpperCase(Locale.ROOT);
        if (!Set.of("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY").contains(reward.tier))
            throw new IllegalArgumentException("nieznana rzadkość: " + reward.tier);
        reward.name = color(String.valueOf(value(row, "name", pretty(reward.material.name()))));
        reward.lore = new ArrayList<>();
        if (row.get("lore") instanceof List<?> lines) for (Object line : lines) reward.lore.add(color(String.valueOf(line)));
        reward.enchants = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : configurationMap(row.get("enchants")).entrySet()) {
            String key = String.valueOf(entry.getKey()).toLowerCase(Locale.ROOT);
            int level = Integer.parseInt(String.valueOf(entry.getValue()));
            if (level <= 0) throw new IllegalArgumentException("poziom zaklęcia musi być większy od zera: " + key);
            reward.enchants.put(key, level);
        }
        for (Map.Entry<?, ?> entry : configurationMap(row.get("contents")).entrySet()) {
            Material material = Material.matchMaterial(String.valueOf(entry.getKey()).trim());
            int amount = Integer.parseInt(String.valueOf(entry.getValue()));
            if (material == null || !material.isItem() || amount <= 0)
                throw new IllegalArgumentException("nieprawidłowa zawartość shulkera: " + entry.getKey());
            reward.contents.put(material.name(), amount);
        }
        return reward;
    }

    private static Map<?, ?> configurationMap(Object value) {
        if (value == null) return Map.of();
        if (value instanceof Map<?, ?> map) return map;
        if (value instanceof org.bukkit.configuration.ConfigurationSection section) return section.getValues(false);
        throw new IllegalArgumentException("enchants i contents muszą być mapami");
    }

    private String chanceForTier(List<Reward> rewards, String tier) {
        long total = rewards.stream().mapToLong(r -> r.weight).sum();
        if (total <= 0) return "0";
        long tierWeight = rewards.stream().filter(r -> r.tier.equalsIgnoreCase(tier))
                .mapToLong(r -> r.weight).sum();
        double percent = tierWeight * 100.0 / total;
        if (percent < 0.01) return String.format(Locale.US, "%.4f", percent);
        if (percent < 1.0) return String.format(Locale.US, "%.2f", percent);
        return String.format(Locale.US, "%.1f", percent);
    }

    private Reward choose(List<Reward> rewards) {
        long total = rewards.stream().mapToLong(r -> r.weight).sum();
        long roll = random.nextLong(Math.max(1L, total));
        for (Reward reward : rewards) {
            roll -= reward.weight;
            if (roll < 0) return reward;
        }
        return rewards.get(rewards.size() - 1);
    }

    private boolean deliverPending(Player player) {
        if (purchases == null || opening.containsKey(player.getUniqueId())) return false;
        try {
            CratePurchaseStore.Purchase purchase = purchases.find(player.getUniqueId());
            if (purchase == null) return false;
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(purchase.reward());
            Reward reward = parseReward(yaml.getValues(false));
            if (!canFitReward(player, reward)) {
                player.sendMessage(ChatColor.YELLOW + "Wygrana ze skrzyni czeka. Zwolnij miejsce i otwórz menu skrzynek, aby ją odebrać.");
                return false;
            }
            ItemStack won = rewardItem(reward, false);
            ItemStack[] before = cloneStorage(player.getInventory().getStorageContents());
            if (!purchases.complete(player.getUniqueId(), purchase.reward(), "LEGENDARY".equals(reward.tier), () -> {
                if (!player.getInventory().addItem(won).isEmpty()) throw new IllegalStateException("Ekwipunek nie pomieścił nagrody");
            }, () -> player.getInventory().setStorageContents(before))) return false;
            try { announceReward(player, reward); }
            catch (RuntimeException ex) { plugin.getLogger().warning("Nagroda została wydana, ale nie odtworzono efektu: " + ex.getMessage()); }
            return true;
        } catch (SQLException | InvalidConfigurationException | RuntimeException ex) {
            plugin.getLogger().warning("Nie udało się odebrać zapisanej nagrody ze skrzyni: " + ex.getMessage());
            player.sendMessage(ChatColor.RED + "Nie udało się odebrać nagrody. Opłacona wygrana pozostaje zapisana; spróbuj ponownie.");
            return false;
        }
    }

    private static ItemStack[] cloneStorage(ItemStack[] contents) {
        ItemStack[] copy = new ItemStack[contents.length];
        for (int i = 0; i < contents.length; i++) copy[i] = contents[i] == null ? null : contents[i].clone();
        return copy;
    }

    static String serializeReward(Reward reward) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("material", reward.material.name()); yaml.set("amount", reward.amount);
        yaml.set("weight", reward.weight); yaml.set("tier", reward.tier); yaml.set("name", reward.name);
        yaml.set("lore", reward.lore); yaml.set("enchants", reward.enchants); yaml.set("contents", reward.contents);
        return yaml.saveToString();
    }

    private void announceReward(Player player, Reward reward) {
        ChatColor tierColor = tierColor(reward.tier);
        player.sendMessage(ChatColor.GOLD + "━━━━━━━━━━━━━━━━━━━━━━━━");
        player.sendMessage(ChatColor.GOLD + "★ " + tierColor + "WYLOSOWANO: " + reward.name
                + ChatColor.GRAY + " ×" + reward.amount);
        player.sendMessage(ChatColor.GRAY + "Rzadkość: " + tierColor + reward.tier);
        player.sendMessage(ChatColor.GOLD + "━━━━━━━━━━━━━━━━━━━━━━━━");
        Bukkit.broadcastMessage(ChatColor.DARK_GRAY + "[Skarbiec] " + tierColor
                + player.getName() + ChatColor.GRAY + " otwiera skrzynię i zdobywa: " + tierColor
                + reward.name + ChatColor.GRAY + " ×" + reward.amount
                + ChatColor.DARK_GRAY + " [" + tierColor + reward.tier + ChatColor.DARK_GRAY + "]");
        player.playSound(player.getLocation(), reward.tier.equals("LEGENDARY") ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.ENTITY_PLAYER_LEVELUP, 1f, reward.tier.equals("LEGENDARY") ? 0.8f : 1.2f);
        if (reward.tier.equals("LEGENDARY")) {
            player.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, player.getLocation().add(0, 1, 0), 50, 0.6, 0.8, 0.6, 0.15);
        } else if (reward.tier.equals("EPIC")) {
            player.getWorld().spawnParticle(Particle.FIREWORK, player.getLocation().add(0, 1, 0), 25, 0.5, 0.7, 0.5, 0.08);
        }
    }

    private ItemStack rewardItem(Reward reward, boolean rolling) {
        ItemStack stack = new ItemStack(reward.material, reward.amount);
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) return stack;

        if (!reward.contents.isEmpty()) {
            if (!(meta instanceof BlockStateMeta blockMeta) || !(blockMeta.getBlockState() instanceof ShulkerBox shulker))
                throw new IllegalArgumentException("contents wymaga nagrody będącej shulker boxem");
            for (Map.Entry<String, Integer> entry : reward.contents.entrySet()) {
                Material material = Material.matchMaterial(entry.getKey());
                if (material == null || !shulker.getInventory().addItem(new ItemStack(material, entry.getValue())).isEmpty())
                    throw new IllegalArgumentException("Nie mieści się zawartość shulkera: " + entry.getKey());
            }
            blockMeta.setBlockState(shulker);
            meta = blockMeta;
        }

        boolean specialReward = !reward.enchants.isEmpty()
                || reward.material == Material.ELYTRA
                || reward.material == Material.SHULKER_BOX || !reward.contents.isEmpty()
                || reward.material == Material.SPAWNER;
        // Zwykłe materiały kończą losowanie jako czyste przedmioty vanilla,
        // dzięki czemu stackują się z identycznymi przedmiotami gracza.
        if (specialReward || rolling) {
            meta.setDisplayName(tierColor(reward.tier) + reward.name);
            List<String> lore = new ArrayList<>();
            lore.add(tierColor(reward.tier) + "✦ " + reward.tier);
            for (String line : reward.lore) lore.add(line);
            if (rolling) lore.add(ChatColor.DARK_GRAY + "Losowanie...");
            meta.setLore(lore);
        }

        if (!reward.enchants.isEmpty()) {
            for (Map.Entry<String,Integer> enchant : reward.enchants.entrySet()) {
                Enchantment type = Enchantment.getByKey(NamespacedKey.minecraft(enchant.getKey().toLowerCase(Locale.ROOT)));
                if (type == null) throw new IllegalArgumentException("Nieznane zaklęcie: " + enchant.getKey());
                if (meta instanceof EnchantmentStorageMeta book) book.addStoredEnchant(type, enchant.getValue(), true);
                else meta.addEnchant(type, enchant.getValue(), true);
            }
        }
        stack.setItemMeta(meta);
        return stack;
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
            case "RARE" -> ChatColor.BLUE;
            case "EPIC" -> ChatColor.RED;
            case "LEGENDARY" -> ChatColor.GOLD;
            default -> ChatColor.GRAY;
        };
    }

    private String pretty(String material) {
        StringJoiner out = new StringJoiner(" ");
        for (String part : material.toLowerCase(Locale.ROOT).split("_"))
            out.add(Character.toUpperCase(part.charAt(0)) + part.substring(1));
        return out.toString();
    }

    private Object value(Map<?,?> map, String key, Object fallback) { return map.containsKey(key) ? map.get(key) : fallback; }

    private String color(String value) {
        return ChatColor.translateAlternateColorCodes('&', value == null ? "" : value);
    }
}
