package pl.dailyquests;

import com.destroystokyo.paper.event.player.PlayerRecipeBookClickEvent;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.view.AnvilView;
import org.bukkit.plugin.Plugin;

/** Verifies inventory transfers before batching quest progress for the current tick. */
final class InventoryQuestListener implements Listener {
    @FunctionalInterface
    interface CraftAward {
        void accept(Player player, Material material, int amount);
    }

    private final Plugin plugin;
    private final Supplier<String> today;
    private final CraftAward craftAward;
    private final Consumer<Player> anvilAward;
    private final Map<UUID, TickBatch> batches = new HashMap<>();

    private static final class TickBatch {
        final Player player;
        final String day;
        final UUID world;
        final Map<Material, Integer> crafts = new EnumMap<>(Material.class);
        Runnable pending;
        int anvilUses;

        TickBatch(Player player, String day) {
            this.player = player;
            this.day = day;
            this.world = player.getWorld().getUID();
        }
    }

    InventoryQuestListener(Plugin plugin, Supplier<String> today, CraftAward craftAward, Consumer<Player> anvilAward) {
        this.plugin = Objects.requireNonNull(plugin);
        this.today = Objects.requireNonNull(today);
        this.craftAward = Objects.requireNonNull(craftAward);
        this.anvilAward = Objects.requireNonNull(anvilAward);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBeforeClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player) completePending(batches.get(player.getUniqueId()));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBeforeDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player) completePending(batches.get(player.getUniqueId()));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClose(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player) completePending(batches.get(player.getUniqueId()));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onRecipeRefill(PlayerRecipeBookClickEvent event) {
        // Recipe-book/space-key refills are separate requests. Settle the prior craft
        // before the recipe request puts fresh ingredients back into the matrix.
        completePending(batches.get(event.getPlayer().getUniqueId()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (event.isCancelled() || !(event.getWhoClicked() instanceof Player player)
                || player.getGameMode() != GameMode.SURVIVAL || !canReceive(event.getAction())
                || !nonEmpty(event.getCurrentItem())) return;
        ItemStack result = event.getCurrentItem().clone();
        CraftingInventory source = event.getInventory();
        ItemStack[] before = snapshot(source.getMatrix());
        if (minimumIngredientAmount(before) == 0) return;
        long limit = (long) result.getAmount() * (event.getAction() == InventoryAction.MOVE_TO_OTHER_INVENTORY
                ? minimumIngredientAmount(before) : 1);
        long heldBefore = countMatching(player, result);
        TickBatch batch = batch(player);
        completePending(batch);
        batch.pending = () -> {
            if (event.isCancelled()) return;
            long received = Math.max(0L, countMatching(player, result) - heldBefore);
            long consumed = (long) consumedRecipes(before, source.getMatrix()) * result.getAmount();
            int amount = (int) Math.min(Integer.MAX_VALUE, Math.min(received, Math.min(limit, consumed)));
            if (amount > 0) batch.crafts.merge(result.getType(), amount,
                    (left, right) -> (int) Math.min(Integer.MAX_VALUE, (long) left + right));
        };
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAnvil(InventoryClickEvent event) {
        if (event.isCancelled() || !(event.getWhoClicked() instanceof Player player)
                || player.getGameMode() != GameMode.SURVIVAL || event.getRawSlot() != 2
                || !(event.getView() instanceof AnvilView view) || !canReceive(event.getAction())
                || !nonEmpty(event.getCurrentItem())) return;
        AnvilInventory source = view.getTopInventory();
        if (!nonEmpty(source.getItem(0))) return;
        int cost = view.getRepairCost();
        int levelsBefore = player.getLevel();
        if (cost <= 0 || levelsBefore < cost) return;
        ItemStack result = event.getCurrentItem().clone();
        ItemStack input = source.getItem(0).clone();
        long heldBefore = countMatching(player, result);
        TickBatch batch = batch(player);
        completePending(batch);
        batch.pending = () -> {
            if (event.isCancelled() || levelsBefore - player.getLevel() < cost) return;
            ItemStack remaining = source.getItem(0);
            if (nonEmpty(remaining) && input.isSimilar(remaining) && remaining.getAmount() >= input.getAmount()) return;
            if (countMatching(player, result) - heldBefore >= result.getAmount()) batch.anvilUses++;
        };
    }

    private TickBatch batch(Player player) {
        UUID id = player.getUniqueId();
        TickBatch existing = batches.get(id);
        if (existing != null && valid(existing)) return existing;
        TickBatch created = new TickBatch(player, today.get());
        batches.put(id, created);
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!batches.remove(id, created) || !valid(created)) return;
            completePending(created);
            created.crafts.forEach((material, amount) -> craftAward.accept(player, material, amount));
            for (int use = 0; use < created.anvilUses; use++) anvilAward.accept(player);
        });
        return created;
    }

    private boolean valid(TickBatch batch) {
        return batch.player.isOnline() && batch.player.getGameMode() == GameMode.SURVIVAL
                && batch.day.equals(today.get()) && batch.world.equals(batch.player.getWorld().getUID());
    }

    private void completePending(TickBatch batch) {
        if (batch == null || batch.pending == null) return;
        Runnable pending = batch.pending;
        batch.pending = null;
        if (valid(batch)) pending.run();
    }

    private static boolean canReceive(InventoryAction action) {
        return switch (action) {
            case PICKUP_ALL, PICKUP_SOME, PICKUP_HALF, PICKUP_ONE, SWAP_WITH_CURSOR,
                    MOVE_TO_OTHER_INVENTORY, HOTBAR_SWAP, COLLECT_TO_CURSOR -> true;
            default -> false;
        };
    }

    private static boolean nonEmpty(ItemStack item) {
        return item != null && item.getAmount() > 0 && item.getType() != Material.AIR;
    }

    private static long countMatching(Player player, ItemStack result) {
        long amount = 0;
        for (ItemStack item : player.getInventory().getContents()) {
            if (nonEmpty(item) && result.isSimilar(item)) amount += item.getAmount();
        }
        ItemStack cursor = player.getItemOnCursor();
        if (nonEmpty(cursor) && result.isSimilar(cursor)) amount += cursor.getAmount();
        return amount;
    }

    private static ItemStack[] snapshot(ItemStack[] matrix) {
        ItemStack[] copy = new ItemStack[matrix.length];
        for (int slot = 0; slot < matrix.length; slot++) {
            if (nonEmpty(matrix[slot])) copy[slot] = matrix[slot].clone();
        }
        return copy;
    }

    private static int minimumIngredientAmount(ItemStack[] matrix) {
        int minimum = Integer.MAX_VALUE;
        for (ItemStack item : matrix) if (nonEmpty(item)) minimum = Math.min(minimum, item.getAmount());
        return minimum == Integer.MAX_VALUE ? 0 : minimum;
    }

    private static int consumedRecipes(ItemStack[] before, ItemStack[] after) {
        if (before.length != after.length) return 0;
        int minimum = Integer.MAX_VALUE;
        for (int slot = 0; slot < before.length; slot++) {
            ItemStack input = before[slot];
            if (!nonEmpty(input)) continue;
            int left = nonEmpty(after[slot]) && input.isSimilar(after[slot]) ? after[slot].getAmount() : 0;
            minimum = Math.min(minimum, Math.max(0, input.getAmount() - left));
        }
        return minimum == Integer.MAX_VALUE ? 0 : minimum;
    }
}
