package pl.dailyquests;

import java.util.Objects;
import java.util.function.Consumer;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDropItemEvent;

/** Observes Paper's completed-brushing drop instead of guessing from block changes. */
final class ArchaeologyQuestListener implements Listener {
    private final Consumer<Player> award;

    ArchaeologyQuestListener(Consumer<Player> award) {
        this.award = Objects.requireNonNull(award);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBrushDrop(BlockDropItemEvent event) {
        if (event.isCancelled() || event.getPlayer().getGameMode() != GameMode.SURVIVAL) return;
        Material original = event.getBlockState().getType();
        if (original != Material.SUSPICIOUS_SAND && original != Material.SUSPICIOUS_GRAVEL) return;

        // Paper 26.3 fires this from BrushableBlockEntity.dropContent before changing
        // suspicious sand/gravel to its ordinary block. Mining fires it after removal.
        if (event.getBlock().getType() != original || event.getItems().stream().noneMatch(item ->
                item.getItemStack().getAmount() > 0 && !item.getItemStack().getType().isAir())) return;
        award.accept(event.getPlayer());
    }
}
