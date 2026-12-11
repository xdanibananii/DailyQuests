package pl.dailyquests;

import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.block.ShulkerBox;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.NamespacedKey;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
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
    private final Map<UUID, Integer> openingCosts = new HashMap<>();
    private final NamespacedKey crateKey;
    private List<Reward> rewardCache;

    private static final class Reward {
        Material material;
        int amount, weight;
        String tier, name;
        List<String> lore;
        Map<String,Integer> enchants;
        Map<String,Integer> contents = new LinkedHashMap<>();
    }

    public CrateSystem(DailyQuestsPlugin plugin) {
        this.plugin = plugin;
        this.crateKey = new NamespacedKey(plugin, "dq_crate_button");
        File rewardsFile = new File(plugin.getDataFolder(), "rewards.yml");
        boolean hadExistingRewards = rewardsFile.exists();
        plugin.saveResource("rewards.yml", false);
        if (hadExistingRewards) migratePristineDefaultRewards(rewardsFile);
        balanceExistingRewards();
        fixExistingRewardLanguage();
        this.db = plugin.database();
        try (Statement st = db.createStatement()) {
            st.executeUpdate("CREATE TABLE IF NOT EXISTS dq_wallet (uuid TEXT PRIMARY KEY, stars INTEGER NOT NULL DEFAULT 0)");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS dq_crate_stats (uuid TEXT PRIMARY KEY, opened INTEGER NOT NULL DEFAULT 0, legendary INTEGER NOT NULL DEFAULT 0)");
        } catch (SQLException ex) {
            plugin.getLogger().severe("Nie można uruchomić systemu skrzynek: " + ex.getMessage());
        }
    }


    private void fixExistingRewardLanguage() {
        File marker = new File(plugin.getDataFolder(), "crate-language-v1.done");
        if (marker.exists()) return;
        File file = new File(plugin.getDataFolder(), "rewards.yml");
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        int changed = 0;
        for (int i = 0; i < yaml.getMapList("rewards").size(); i++) {
            String base = "rewards." + i + ".";
            String material = yaml.getString(base + "material", "");
            int amount = yaml.getInt(base + "amount", 1);
            String name = ChatColor.stripColor(color(yaml.getString(base + "name", "")));
            if ("GOLDEN_APPLE".equalsIgnoreCase(material) && amount == 1
                    && "Złote jabłka".equalsIgnoreCase(name)) {
                yaml.set(base + "name", "&7Złote jabłko");
                changed++;
            }
            if ("DIAMOND".equalsIgnoreCase(material) && amount == 2) {
                List<String> lore = yaml.getStringList(base + "lore");
                for (int line = 0; line < lore.size(); line++) {
                    if (lore.get(line).equalsIgnoreCase("&7Trzy błyszczące diamenty")
                            || lore.get(line).equalsIgnoreCase("&7Dwa błyszczące diamenty")) {
                        lore.set(line, amount == 1 ? "&7Jeden błyszczący diament" : "&7Dwa błyszczące diamenty");
                        changed++;
                    } else if (lore.get(line).equalsIgnoreCase("&7Trzy diamenty")
                            || lore.get(line).equalsIgnoreCase("&7Dwa diamenty")) {
                        lore.set(line, amount == 1 ? "&7Jeden diament" : "&7Dwa diamenty");
                        changed++;
                    }
                }
                yaml.set(base + "lore", lore);
            }
        }
        try {
            if (changed > 0) yaml.save(file);
            marker.createNewFile();
            if (changed > 0) plugin.getLogger().info("Poprawiono nazwy i opisy nagród w rewards.yml (" + changed + " zmian).");
        } catch (java.io.IOException ex) {
            plugin.getLogger().warning("Nie udało się poprawić języka nagród w rewards.yml: " + ex.getMessage());
        }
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
                plugin.saveResource("rewards.yml", true);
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
        File marker = new File(plugin.getDataFolder(), "rewards-validation-v3.done");

        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        if (!hasValidRewardPool(yaml)) {
            File backup = new File(plugin.getDataFolder(), "rewards.yml.corrupt.bak");
            if (backup.exists()) backup = new File(plugin.getDataFolder(),
                    "rewards.yml.corrupt-" + System.currentTimeMillis() + ".bak");

            try {
                if (file.exists()) Files.copy(file.toPath(), backup.toPath(), StandardCopyOption.COPY_ATTRIBUTES);
                plugin.saveResource("rewards.yml", true);
                yaml = YamlConfiguration.loadConfiguration(file);
                if (!hasValidRewardPool(yaml)) {
                    plugin.getLogger().severe("Domyślny rewards.yml również jest nieprawidłowy. System skrzynek pozostaje wyłączony.");
                    return;
                }
                plugin.getLogger().warning("Wykryto uszkodzony rewards.yml. Zapisano kopię jako "
                        + backup.getName() + " i przywrócono domyślną pulę nagród.");
            } catch (java.io.IOException | IllegalArgumentException ex) {
                plugin.getLogger().severe("Nie udało się zabezpieczyć lub przywrócić rewards.yml: " + ex.getMessage());
                return;
            }
        }

        File oddsMarker = new File(plugin.getDataFolder(), "crate-odds-v7.done");
        if (!oddsMarker.exists()) {
            // Nowe wagi stosujemy wyłącznie do niezmodyfikowanego pliku domyślnego.
            // Konfiguracje administratorów zachowują własne wagi i proporcje.
            if (isCurrentDefaultRewards(file)) {
            Map<String, Integer> tierTotals = Map.of(
                    "COMMON", 6000,
                    "UNCOMMON", 2500,
                    "RARE", 1000,
                    "EPIC", 400,
                    "LEGENDARY", 100
            );
            Map<String, Integer> tierCounts = new HashMap<>();
            Map<String, Integer> tierIndexes = new HashMap<>();
            for (Map<?, ?> row : yaml.getMapList("rewards")) {
                Object tierValue = row.get("tier");
                String tier = (tierValue == null ? "COMMON" : String.valueOf(tierValue)).toUpperCase(Locale.ROOT);
                if (!tierTotals.containsKey(tier)) tier = "COMMON";
                tierCounts.merge(tier, 1, Integer::sum);
            }

            for (int i = 0; i < yaml.getMapList("rewards").size(); i++) {
                String base = "rewards." + i + ".";
                String tier = yaml.getString(base + "tier", "COMMON").toUpperCase(Locale.ROOT);
                if (!tierTotals.containsKey(tier)) tier = "COMMON";
                int count = tierCounts.getOrDefault(tier, 1);
                int index = tierIndexes.merge(tier, 1, Integer::sum) - 1;
                int target = tierTotals.get(tier);
                int weight = target / count + (index < target % count ? 1 : 0);
                yaml.set(base + "weight", weight);
            }
            try {
                yaml.save(file);
            } catch (java.io.IOException ex) {
                plugin.getLogger().warning("Nie udało się zapisać nowych szans nagród: " + ex.getMessage());
            }
            }
            try {
                oddsMarker.createNewFile();
            } catch (java.io.IOException ex) {
                plugin.getLogger().warning("Nie udało się zapisać znacznika migracji szans nagród: " + ex.getMessage());
            }
        }

        if (!marker.exists()) {
            try {
                marker.createNewFile();
            } catch (java.io.IOException ex) {
                plugin.getLogger().warning("Nie udało się zapisać znacznika walidacji nagród: " + ex.getMessage());
            }
        }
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

    private boolean hasValidRewardPool(YamlConfiguration yaml) {
        List<Map<?, ?>> rows = yaml.getMapList("rewards");
        if (rows.isEmpty()) return false;

        int validRewards = 0;
        long totalWeight = 0;
        for (Map<?, ?> row : rows) {
            try {
                Object materialValue = row.get("material");
                Object amountValue = row.get("amount");
                Object weightValue = row.get("weight");
                if (materialValue == null || amountValue == null || weightValue == null) continue;
                Material material = Material.matchMaterial(String.valueOf(materialValue).trim());
                int amount = Integer.parseInt(String.valueOf(amountValue));
                int weight = Integer.parseInt(String.valueOf(weightValue));
                if (material == null || !material.isItem() || amount <= 0 || weight <= 0) continue;
                validRewards++;
                totalWeight += weight;
            } catch (RuntimeException ignored) {
                // Pojedynczy błędny wpis nie unieważnia całej puli.
            }
        }
        return validRewards > 0 && totalWeight > 0;
    }

    public void close() {
        // Jeśli serwer wyłącza plugin w trakcie animacji, gracz nie może stracić opłaty.
        for (Map.Entry<UUID, BukkitTask> entry : opening.entrySet()) {
            entry.getValue().cancel();
            Integer cost = openingCosts.get(entry.getKey());
            if (cost != null) refund(entry.getKey(), cost);
        }
        opening.clear();
        openingCosts.clear();
    }

    public int getStars(UUID uuid) {
        if (db == null) return 0;
        try (PreparedStatement q = db.prepareStatement("SELECT stars FROM dq_wallet WHERE uuid=?")) {
            q.setString(1, uuid.toString());
            try (ResultSet r = q.executeQuery()) { return r.next() ? r.getInt(1) : 0; }
        } catch (SQLException ex) {
            plugin.getLogger().warning("Błąd odczytu gwiazdek: " + ex.getMessage());
            return 0;
        }
    }

    public void awardStars(Player player, int amount) {
        if (db == null || amount <= 0) return;
        try (PreparedStatement st = db.prepareStatement(
                "INSERT INTO dq_wallet(uuid,stars) VALUES(?,?) ON CONFLICT(uuid) DO UPDATE SET stars=stars+excluded.stars")) {
            st.setString(1, player.getUniqueId().toString());
            st.setInt(2, amount);
            st.executeUpdate();
            player.sendMessage(ChatColor.GOLD + "★ " + ChatColor.YELLOW + "+" + amount
                    + " gwiazdek! " + ChatColor.GRAY + "Saldo: " + ChatColor.WHITE + getStars(player.getUniqueId()) + " ★");
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.4f);
        } catch (SQLException ex) {
            plugin.getLogger().warning("Błąd przyznawania gwiazdek: " + ex.getMessage());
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

    public void open(Player player) {
        if (db == null) {
            player.sendMessage(ChatColor.RED + "System skrzynek jest chwilowo niedostępny.");
            return;
        }
        Inventory inv = Bukkit.createInventory(null, 27, TITLE);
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
        if (!TITLE.equals(event.getView().getTitle())) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (opening.containsKey(player.getUniqueId())) return;
        // Podczas animacji używamy osobnego, 6-rzędowego GUI. Kliknięcia
        // w nim są blokowane, a wybór skrzyni jest możliwy tylko w menu 3-rzędowym.
        if (event.getView().getTopInventory().getSize() != 27) return;
        int slot = event.getRawSlot();
        if (slot != 11 && slot != 15) return;
        boolean basic = slot == 11;
        int cost = basic ? BASIC_COST : PREMIUM_COST;
        List<Reward> availableRewards = rewardsForCrate(basic);
        if (availableRewards.isEmpty()) {
            player.sendMessage(ChatColor.RED + "Pula nagród jest chwilowo niedostępna.");
            return;
        }
        Reward selectedReward = choose(availableRewards);
        if (!canFitReward(player, selectedReward)) {
            player.sendMessage(ChatColor.RED + "Zwolnij miejsce w ekwipunku, aby rozpocząć losowanie.");
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.7f);
            return;
        }
        if (!spend(player.getUniqueId(), cost)) {
            player.sendMessage(ChatColor.RED + "Nie masz wystarczająco gwiazdek! Potrzebujesz " + cost + " ★.");
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.7f);
            open(player);
            return;
        }
        beginOpening(player, cost, basic, selectedReward);
    }

    @EventHandler public void onDrag(InventoryDragEvent event) {
        if (TITLE.equals(event.getView().getTitle())) event.setCancelled(true);
    }

    private boolean spend(UUID uuid, int amount) {
        if (db == null) return false;
        try (PreparedStatement st = db.prepareStatement("UPDATE dq_wallet SET stars=stars-? WHERE uuid=? AND stars>=?")) {
            st.setInt(1, amount);
            st.setString(2, uuid.toString());
            st.setInt(3, amount);
            return st.executeUpdate() == 1;
        } catch (SQLException ex) {
            plugin.getLogger().warning("Błąd pobierania gwiazdek: " + ex.getMessage());
            return false;
        }
    }

    private List<Reward> rewardsForCrate(boolean basic) {
        List<Reward> rewards = loadRewards();
        if (!basic) return rewards;
        List<Reward> basicRewards = new ArrayList<>();
        for (Reward original : rewards) {
            if (!original.tier.equals("COMMON") && !original.tier.equals("UNCOMMON")) continue;
            // Tańsza skrzynia ma mniejsze ilości i nie zawiera muszli shulkera.
            if (original.material == Material.SHULKER_SHELL) continue;
            Reward reduced = new Reward();
            reduced.material = original.material;
            reduced.amount = Math.max(1, (original.amount + 1) / 2);
            reduced.weight = original.weight;
            reduced.tier = original.tier;
            reduced.name = original.name;
            reduced.lore = original.lore;
            reduced.enchants = original.enchants;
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

    private void beginOpening(Player player, int cost, boolean basic, Reward won) {
        List<Reward> rewards = rewardsForCrate(basic);
        if (rewards.isEmpty()) {
            awardStars(player, cost);
            player.sendMessage(ChatColor.RED + "Pula nagród jest nieprawidłowa lub pusta. Gwiazdki zwrócono; administrator powinien sprawdzić rewards.yml.");
            open(player);
            return;
        }

        // CS-style roulette: a strip of rewards moves from right to left.
        // The winning reward is fixed before the animation and stops under the center marker.
        final int winnerIndex = 48;
        final int finalOffset = winnerIndex - 4;
        List<Reward> strip = new ArrayList<>();
        for (int i = 0; i <= winnerIndex + 4; i++) strip.add(choose(rewards));
        strip.set(winnerIndex, won);

        Inventory inv = Bukkit.createInventory(null, 54, TITLE);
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
                if (!player.isOnline()) {
                    cancel();
                    opening.remove(player.getUniqueId());
                    openingCosts.remove(player.getUniqueId());
                    refund(player.getUniqueId(), cost);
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
                    openingCosts.remove(player.getUniqueId());
                    inv.setItem(22, rewardItem(won, false));
                    player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 1.6f);
                    deliver(player, won);
                    return;
                }

                // Fast start, then increasingly long pauses for a satisfying stop.
                ticksUntilMove = remaining > 25 ? 0 : remaining > 15 ? 1
                        : remaining > 9 ? 2 : remaining > 5 ? 3 : remaining > 2 ? 5 : 8;
            }
        }.runTaskTimer(plugin, 1L, 1L);
        opening.put(player.getUniqueId(), task);
        openingCosts.put(player.getUniqueId(), cost);
    }

    private List<Reward> loadRewards() {
        if (rewardCache != null) return rewardCache;

        // Plik może zostać zmieniony lub uszkodzony już po starcie serwera.
        // Sprawdzamy go ponownie przed pierwszym losowaniem i odtwarzamy zasób z JAR-a.
        balanceExistingRewards();

        File file = new File(plugin.getDataFolder(), "rewards.yml");
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        List<Reward> result = new ArrayList<>();
        int rowNumber = 0;
        for (Map<?, ?> row : yaml.getMapList("rewards")) {
            rowNumber++;
            try {
                Reward reward = new Reward();
                Object materialValue = row.get("material");
                if (materialValue == null) throw new IllegalArgumentException("brak material");
                reward.material = Material.matchMaterial(String.valueOf(materialValue).trim());
                if (reward.material == null || !reward.material.isItem())
                    throw new IllegalArgumentException("nieznany lub niedozwolony material: " + materialValue);
                reward.amount = Integer.parseInt(String.valueOf(value(row, "amount", 1)));
                reward.weight = Integer.parseInt(String.valueOf(value(row, "weight", 1)));
                if (reward.amount <= 0) throw new IllegalArgumentException("amount musi być większe od zera");
                if (reward.weight <= 0) throw new IllegalArgumentException("weight musi być większe od zera");
                reward.tier = String.valueOf(value(row, "tier", "COMMON")).toUpperCase(Locale.ROOT);
                reward.name = color(String.valueOf(value(row, "name", pretty(reward.material.name()))));
                Object loreValue = row.get("lore");
                reward.lore = new ArrayList<>();
                if (loreValue instanceof List<?> lines) for (Object line : lines) reward.lore.add(color(String.valueOf(line)));
                reward.enchants = new LinkedHashMap<>();
                Object enchValue = row.get("enchants");
                if (enchValue instanceof Map<?,?> enchants) for (Map.Entry<?,?> entry : enchants.entrySet())
                    reward.enchants.put(String.valueOf(entry.getKey()), Integer.parseInt(String.valueOf(entry.getValue())));
                Object contentsValue = row.get("contents");
                if (contentsValue instanceof Map<?,?> contents) {
                    for (Map.Entry<?,?> entry : contents.entrySet()) {
                        Material contentMaterial = Material.matchMaterial(String.valueOf(entry.getKey()).trim());
                        int contentAmount = Integer.parseInt(String.valueOf(entry.getValue()));
                        if (contentMaterial == null || !contentMaterial.isItem() || contentAmount <= 0) {
                            throw new IllegalArgumentException("nieprawidłowa zawartość shulker boxa: " + entry.getKey());
                        }
                        reward.contents.put(contentMaterial.name(), contentAmount);
                    }
                }
                result.add(reward);
            } catch (Exception ex) {
                plugin.getLogger().warning("Pominięto rewards.yml, wpis #" + rowNumber + ": " + ex.getMessage());
            }
        }
        if (result.isEmpty()) plugin.getLogger().severe("Nie wczytano żadnej poprawnej nagrody z rewards.yml. Sprawdź wpisy rewards (material, amount, weight); gwiazdki nie zostaną pobrane.");
        else plugin.getLogger().info("Wczytano "+result.size()+" poprawnych pozycji nagród do skrzynki.");
        rewardCache = List.copyOf(result);
        return rewardCache;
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

    private void deliver(Player player, Reward reward) {
        ItemStack won = rewardItem(reward, false);
        Map<Integer, ItemStack> overflow = player.getInventory().addItem(won);
        overflow.values().forEach(item -> player.getWorld().dropItemNaturally(player.getLocation(), item));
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
        updateStats(player.getUniqueId(), reward.tier.equals("LEGENDARY"));
        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (player.isOnline()) open(player); }, 50L);
    }

    private void refund(UUID uuid, int amount) {
        if (db == null) return;
        try (PreparedStatement st = db.prepareStatement(
                "INSERT INTO dq_wallet(uuid,stars) VALUES(?,?) ON CONFLICT(uuid) DO UPDATE SET stars=stars+excluded.stars")) {
            st.setString(1, uuid.toString());
            st.setInt(2, amount);
            st.executeUpdate();
        } catch (SQLException ex) {
            plugin.getLogger().warning("Nie udało się zwrócić gwiazdek: " + ex.getMessage());
        }
    }

    private void updateStats(UUID uuid, boolean legendary) {
        if (db == null) return;
        try (PreparedStatement st = db.prepareStatement(
                "INSERT INTO dq_crate_stats(uuid,opened,legendary) VALUES(?,1,?) ON CONFLICT(uuid) DO UPDATE SET opened=opened+1,legendary=legendary+excluded.legendary")) {
            st.setString(1, uuid.toString());
            st.setInt(2, legendary ? 1 : 0);
            st.executeUpdate();
        } catch (SQLException ex) { plugin.getLogger().warning("Błąd statystyk skrzynek: " + ex.getMessage()); }
    }

    private ItemStack rewardItem(Reward reward, boolean rolling) {
        ItemStack stack = new ItemStack(reward.material, reward.amount);
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) return stack;

        if (!reward.contents.isEmpty() && meta instanceof BlockStateMeta blockMeta
                && blockMeta.getBlockState() instanceof ShulkerBox shulker) {
            for (Map.Entry<String, Integer> entry : reward.contents.entrySet()) {
                Material material = Material.matchMaterial(entry.getKey());
                if (material == null) continue;
                Map<Integer, ItemStack> overflow = shulker.getInventory().addItem(
                        new ItemStack(material, entry.getValue()));
                if (!overflow.isEmpty()) {
                    plugin.getLogger().warning("Nie zmieściła się cała zawartość nagrody SHULKER_BOX: " + entry.getKey());
                }
            }
            blockMeta.setBlockState(shulker);
            meta = blockMeta;
        }

        boolean specialReward = !reward.enchants.isEmpty()
                || reward.material == Material.ELYTRA
                || reward.material == Material.SHULKER_BOX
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
                if (type != null) meta.addEnchant(type, enchant.getValue(), true);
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
