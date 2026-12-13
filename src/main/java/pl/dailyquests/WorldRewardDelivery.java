package pl.dailyquests;

import org.bukkit.Material;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Exact inventory snapshot and tracked overflow for one synchronous reward attempt. */
final class WorldRewardDelivery {
    private final Player player;
    private final ItemStack[] before;
    private final List<Item> dropped = new ArrayList<>();

    WorldRewardDelivery(Player player) {
        this.player = player;
        this.before = copy(player.getInventory().getStorageContents());
    }

    void remove(Material material, int amount) {
        ItemStack[] contents = copy(player.getInventory().getStorageContents());
        int left = amount;
        for (int slot = 0; slot < contents.length && left > 0; slot++) {
            ItemStack stack = contents[slot];
            if (stack == null || stack.getType() != material) continue;
            int take = Math.min(left, stack.getAmount());
            left -= take;
            if (take == stack.getAmount()) contents[slot] = null;
            else stack.setAmount(stack.getAmount() - take);
        }
        if (left != 0) throw new IllegalStateException("Brak wymaganej zapłaty");
        player.getInventory().setStorageContents(contents);
    }

    void add(ItemStack stack, boolean allowDrop) {
        Map<Integer, ItemStack> overflow = player.getInventory().addItem(stack);
        if (!allowDrop && !overflow.isEmpty()) throw new IllegalStateException("Brak miejsca na nagrodę");
        for (ItemStack extra : overflow.values()) {
            Item entity = player.getWorld().dropItemNaturally(player.getLocation(), extra);
            dropped.add(entity);
            if (!entity.isValid()) throw new IllegalStateException("Wydanie przedmiotu zostało anulowane");
        }
    }

    void restore() {
        RuntimeException failure = null;
        for (Item entity : dropped) {
            try { entity.remove(); }
            catch (RuntimeException ex) {
                if (failure == null) failure = ex;
                else failure.addSuppressed(ex);
            }
        }
        try { player.getInventory().setStorageContents(copy(before)); }
        catch (RuntimeException ex) {
            if (failure == null) failure = ex;
            else failure.addSuppressed(ex);
        }
        if (failure != null) throw failure;
    }

    private static ItemStack[] copy(ItemStack[] contents) {
        ItemStack[] result = new ItemStack[contents.length];
        for (int slot = 0; slot < contents.length; slot++) {
            result[slot] = contents[slot] == null ? null : contents[slot].clone();
        }
        return result;
    }
}
