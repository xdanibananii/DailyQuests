package pl.dailyquests;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.BrewEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.BrewerInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/** Counts a newly brewed bottle once, after a player actually receives it. */
final class BrewingQuestListener implements Listener {
    private final Plugin plugin;
    private final Supplier<String> today;
    private final Consumer<Player> award;
    private final NamespacedKey brewedKey;

    BrewingQuestListener(Plugin plugin, Supplier<String> today, Consumer<Player> award) {
        this.plugin = Objects.requireNonNull(plugin);
        this.today = Objects.requireNonNull(today);
        this.award = Objects.requireNonNull(award);
        // Keep the existing key so bottles brewed before this update still work.
        this.brewedKey = new NamespacedKey(plugin, "quest_brewed");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBrew(BrewEvent event) {
        if (event.isCancelled()) return;
        var results = event.getResults();
        for (int slot = 0; slot < Math.min(3, results.size()); slot++) {
            ItemStack result = results.get(slot);
            ItemStack input = event.getContents().getItem(slot);
            if (result == null || result.getAmount() <= 0 || result.isSimilar(input)
                    || !(result.getItemMeta() instanceof PotionMeta)) continue;

            // BrewEvent exposes mutable results, but the input must never be edited.
            ItemStack tagged = result.clone();
            ItemMeta meta = tagged.getItemMeta();
            meta.getPersistentDataContainer().set(brewedKey, PersistentDataType.STRING,
                    UUID.randomUUID().toString());
            tagged.setItemMeta(meta);
            results.set(slot, tagged);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTake(InventoryClickEvent event) {
        if (event.isCancelled() || !(event.getWhoClicked() instanceof Player player)
                || !(event.getView().getTopInventory() instanceof BrewerInventory brewer)
                || !canReceiveBottle(event.getAction())) return;

        if (event.getAction() == InventoryAction.COLLECT_TO_CURSOR) {
            // Double-click can collect from the top inventory while a bottom slot is clicked.
            for (int slot = 0; slot < 3; slot++) observeTake(event, player, brewer, slot);
        } else if (event.getClickedInventory() == brewer && event.getSlot() >= 0 && event.getSlot() < 3) {
            observeTake(event, player, brewer, event.getSlot());
        }
    }

    private static boolean canReceiveBottle(InventoryAction action) {
        return switch (action) {
            case PICKUP_ALL, PICKUP_SOME, PICKUP_HALF, PICKUP_ONE, SWAP_WITH_CURSOR,
                    MOVE_TO_OTHER_INVENTORY, HOTBAR_SWAP, COLLECT_TO_CURSOR -> true;
            default -> false;
        };
    }

    private void observeTake(InventoryClickEvent event, Player player, BrewerInventory brewer, int slot) {
        String token = token(brewer.getItem(slot));
        if (token == null || playerHasToken(player, token)) return;
        String day = today.get();
        UUID world = player.getWorld().getUID();
        boolean survival = player.getGameMode() == GameMode.SURVIVAL;

        plugin.getServer().getScheduler().runTask(plugin, () -> {
            // InventoryAction is only a prediction. Check the completed transfer instead.
            if (event.isCancelled() || !player.isOnline() || brewerHasToken(brewer, token)) return;
            if (!consumeReceivedToken(player, token)) return;

            // Consume tokens from creative transfers too; they cannot be banked by reinsertion.
            if (survival && player.getGameMode() == GameMode.SURVIVAL
                    && day.equals(today.get()) && world.equals(player.getWorld().getUID())) {
                award.accept(player);
            }
        });
    }

    private boolean brewerHasToken(BrewerInventory brewer, String token) {
        for (int slot = 0; slot < 3; slot++) {
            if (token.equals(token(brewer.getItem(slot)))) return true;
        }
        return false;
    }

    private boolean playerHasToken(Player player, String token) {
        if (token.equals(token(player.getItemOnCursor()))) return true;
        for (ItemStack item : player.getInventory().getContents()) {
            if (token.equals(token(item))) return true;
        }
        return false;
    }

    private boolean consumeReceivedToken(Player player, String token) {
        boolean consumed = false;
        ItemStack cursor = withoutToken(player.getItemOnCursor(), token);
        if (cursor != null) {
            player.setItemOnCursor(cursor);
            consumed = true;
        }
        PlayerInventory inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack cleaned = withoutToken(inventory.getItem(slot), token);
            if (cleaned == null) continue;
            inventory.setItem(slot, cleaned);
            consumed = true;
        }
        // Removing the marker also prevents queued clicks in the same tick from counting twice.
        return consumed;
    }

    private ItemStack withoutToken(ItemStack item, String expected) {
        if (!expected.equals(token(item))) return null;
        ItemStack cleaned = item.clone();
        ItemMeta meta = cleaned.getItemMeta();
        meta.getPersistentDataContainer().remove(brewedKey);
        cleaned.setItemMeta(meta);
        return cleaned;
    }

    private String token(ItemStack item) {
        if (item == null || item.getAmount() <= 0 || !(item.getItemMeta() instanceof PotionMeta meta)) return null;
        return meta.getPersistentDataContainer().get(brewedKey, PersistentDataType.STRING);
    }
}
