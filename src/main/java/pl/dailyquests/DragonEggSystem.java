package pl.dailyquests;

import io.papermc.paper.event.block.BlockBreakBlockEvent;
import io.papermc.paper.persistence.PersistentDataContainerView;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Item;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDropItemEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.sql.SQLException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.ListIterator;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/** Carries a recorded dragon trophy through the normal item, block and falling-block forms. */
final class DragonEggSystem implements Listener {
    private static final Locale POLISH = Locale.forLanguageTag("pl-PL");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM uuuu, HH:mm z", POLISH);

    private final DailyQuestsPlugin plugin;
    private final DragonFightStore fights;
    private final NamespacedKey numberKey;
    private final NamespacedKey dragonKey;
    private final NamespacedKey fallingItemKey;
    private final Map<BlockPosition, Object> pendingEdits = new HashMap<>();
    private final Set<Runnable> confirmations = new LinkedHashSet<>();

    private record Identity(long number, UUID dragonId) { }
    private record BlockPosition(UUID world, int x, int y, int z) { }

    DragonEggSystem(DailyQuestsPlugin plugin, DragonFightStore fights) {
        this.plugin = plugin;
        this.fights = fights;
        this.numberKey = new NamespacedKey(plugin, "dragon_egg_number");
        this.dragonKey = new NamespacedKey(plugin, "dragon_egg_dragon");
        this.fallingItemKey = new NamespacedKey(plugin, "dragon_egg_item");
    }

    ItemStack createEgg(DragonFightStore.KillRecord kill) {
        if (kill.eggNumber() <= 0) throw new IllegalArgumentException("Jajko musi mieć zapisany numer");
        ItemStack egg = ItemStack.of(Material.DRAGON_EGG, 1);
        ItemMeta meta = egg.getItemMeta();
        meta.setDisplayName("§5§lJajo smoka Endu #" + kill.eggNumber());
        meta.setLore(lore(kill, plugin.questZone()));
        writeIdentity(meta.getPersistentDataContainer(), new Identity(kill.eggNumber(), kill.dragonId()));
        egg.setItemMeta(meta);
        return egg;
    }

    static List<String> lore(DragonFightStore.KillRecord kill, ZoneId zone) {
        List<String> lines = new ArrayList<>();
        lines.add("§7Poziom smoka: §f" + kill.level());
        lines.add("§7Pokonany: §f" + DATE.withZone(zone).format(kill.killedAt()));
        lines.add("§7Świat: §f" + kill.worldName());
        lines.add("");
        lines.add("§dUczestnicy walki:");
        if (kill.participants().isEmpty()) lines.add("§7Brak przypisanych obrażeń graczy.");
        for (DragonFightStore.Participant participant : kill.participants()) {
            lines.add("§f" + participant.name() + "§7: §f" + decimal(participant.damage())
                    + " obrażeń §7(" + decimal(participant.percent()) + "%)");
        }
        return List.copyOf(lines);
    }

    private static String decimal(double value) {
        return String.format(POLISH, "%.1f", value);
    }

    /** A display name, an unknown number or a number belonging to another fight is not an identity. */
    OptionalLong eggNumber(ItemStack item) throws SQLException {
        Optional<DragonFightStore.KillRecord> kill = recordedEgg(item);
        return kill.isPresent() ? OptionalLong.of(kill.get().eggNumber()) : OptionalLong.empty();
    }

    OptionalLong eggNumber(Item item) throws SQLException {
        return eggNumber(item.getItemStack());
    }

    void tagItemEntity(Item item, DragonFightStore.KillRecord kill) {
        writeIdentity(item.getPersistentDataContainer(), new Identity(kill.eggNumber(), kill.dragonId()));
    }

    private Optional<DragonFightStore.KillRecord> recordedEgg(ItemStack item) throws SQLException {
        Identity identity = identity(item);
        if (identity == null) return Optional.empty();
        return fights.findKillByEggNumber(identity.number())
                .filter(kill -> kill.dragonId().equals(identity.dragonId()));
    }

    private Identity identity(ItemStack item) {
        if (item == null || item.getType() != Material.DRAGON_EGG) return null;
        return identity(item.getPersistentDataContainer());
    }

    private Identity identity(PersistentDataContainerView data) {
        Long number = data.get(numberKey, PersistentDataType.LONG);
        String dragon = data.get(dragonKey, PersistentDataType.STRING);
        if (number == null || number <= 0 || dragon == null) return null;
        try { return new Identity(number, UUID.fromString(dragon)); }
        catch (IllegalArgumentException ex) { return null; }
    }

    private void writeIdentity(PersistentDataContainer data, Identity identity) {
        data.set(numberKey, PersistentDataType.LONG, identity.number());
        data.set(dragonKey, PersistentDataType.STRING, identity.dragonId().toString());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (event.getBlockPlaced().getType() != Material.DRAGON_EGG || !event.canBuild()) return;
        ItemStack held = event.getItemInHand();
        PersistentDataContainerView data = held.getPersistentDataContainer();
        boolean marked = data.has(numberKey) || data.has(dragonKey);
        if (!marked) {
            // A plain egg placed at a formerly occupied coordinate must not inherit its trophy.
            stage(event.getBlockPlaced(), null).confirm(true);
            return;
        }
        try {
            Optional<DragonFightStore.KillRecord> kill = recordedEgg(held);
            if (kill.isEmpty()) {
                event.setCancelled(true);
                event.getPlayer().sendMessage("§cNie można potwierdzić pochodzenia tego jajka smoka.");
                return;
            }
            byte[] snapshot = createEgg(kill.get()).serializeAsBytes();
            BlockEdit edit = stage(event.getBlockPlaced(), snapshot);
            later(() -> edit.confirm(!event.isCancelled() && event.canBuild()
                    && event.getBlockPlaced().getType() == Material.DRAGON_EGG));
        } catch (SQLException | RuntimeException ex) {
            event.setCancelled(true);
            event.getPlayer().sendMessage("§cNie udało się zachować danych jajka. Spróbuj ponownie.");
            log("Nie zapisano metadanych postawionego jajka smoka", ex);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTeleport(BlockFromToEvent event) {
        Block source = event.getBlock();
        if (source.getType() != Material.DRAGON_EGG) return;
        byte[] snapshot = blockItem(source);
        if (snapshot == null) return;
        Block target = event.getToBlock();
        BlockEdit from = null;
        BlockEdit to = null;
        try {
            from = stage(source, null);
            to = stage(target, snapshot);
            BlockEdit sourceEdit = from, targetEdit = to;
            later(() -> {
                sourceEdit.confirm(!event.isCancelled() && source.getType() != Material.DRAGON_EGG);
                targetEdit.confirm(!event.isCancelled() && target.getType() == Material.DRAGON_EGG);
            });
        } catch (RuntimeException ex) {
            event.setCancelled(true);
            if (from != null) from.confirm(false);
            if (to != null) to.confirm(false);
            log("Nie przeniesiono metadanych teleportowanego jajka smoka", ex);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFallingChange(EntityChangeBlockEvent event) {
        if (!(event.getEntity() instanceof FallingBlock falling)
                || falling.getBlockData().getMaterial() != Material.DRAGON_EGG) return;
        Block block = event.getBlock();
        if (block.getType() == Material.DRAGON_EGG && event.getTo() != Material.DRAGON_EGG) {
            byte[] snapshot = blockItem(block);
            if (snapshot == null) return;
            BlockEdit source = null;
            try {
                falling.getPersistentDataContainer().set(fallingItemKey, PersistentDataType.BYTE_ARRAY, snapshot);
                source = stage(block, null);
                BlockEdit edit = source;
                later(() -> {
                    // A later placement can already occupy the old source. Its newer edit must
                    // not strip the identity from the falling egg that has left that coordinate.
                    boolean moved = !event.isCancelled()
                            && (!edit.current() || block.getType() != Material.DRAGON_EGG);
                    edit.confirm(moved);
                    if (!moved) falling.getPersistentDataContainer().remove(fallingItemKey);
                });
            } catch (RuntimeException ex) {
                event.setCancelled(true);
                if (source != null) source.confirm(false);
                falling.getPersistentDataContainer().remove(fallingItemKey);
                log("Nie zachowano metadanych spadającego jajka smoka", ex);
            }
        } else if (event.getTo() == Material.DRAGON_EGG) {
            byte[] snapshot = falling.getPersistentDataContainer().get(fallingItemKey, PersistentDataType.BYTE_ARRAY);
            BlockEdit target = null;
            try {
                target = stage(block, snapshot);
                BlockEdit edit = target;
                later(() -> edit.confirm(!event.isCancelled() && block.getType() == Material.DRAGON_EGG));
            } catch (RuntimeException ex) {
                event.setCancelled(true);
                if (target != null) target.confirm(false);
                log("Nie zachowano metadanych lądującego jajka smoka", ex);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFallingDrop(EntityDropItemEvent event) {
        if (!(event.getEntity() instanceof FallingBlock falling)) return;
        byte[] snapshot = falling.getPersistentDataContainer().get(fallingItemKey, PersistentDataType.BYTE_ARRAY);
        if (snapshot == null || event.getItemDrop().getItemStack().getType() != Material.DRAGON_EGG) return;
        try { restoreDrop(event.getItemDrop(), snapshot); }
        catch (RuntimeException ex) {
            event.setCancelled(true);
            log("Nie odtworzono przedmiotu spadającego jajka smoka", ex);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPistonDrop(BlockBreakBlockEvent event) {
        if (event.getBlock().getType() != Material.DRAGON_EGG) return;
        byte[] snapshot = blockItem(event.getBlock());
        if (snapshot == null) return;
        // Paper invokes this exact hook for a piston-destroyed egg, before spawning its drops.
        ItemStack restored = restoreItem(snapshot);
        boolean replaced = false;
        for (ListIterator<ItemStack> drops = event.getDrops().listIterator(); drops.hasNext();) {
            ItemStack drop = drops.next();
            if (drop.getType() != Material.DRAGON_EGG) continue;
            if (replaced) drops.remove();
            else { drops.set(restored); replaced = true; }
        }
        BlockEdit edit = stage(event.getBlock(), null);
        later(() -> edit.confirm(event.getBlock().getType() != Material.DRAGON_EGG));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerDrop(BlockDropItemEvent event) {
        if (event.getBlockState().getType() != Material.DRAGON_EGG) return;
        byte[] snapshot = blockItem(event.getBlock());
        if (snapshot == null) return;
        boolean replaced = false;
        for (ListIterator<Item> drops = event.getItems().listIterator(); drops.hasNext();) {
            Item drop = drops.next();
            if (drop.getItemStack().getType() != Material.DRAGON_EGG) continue;
            if (replaced) drops.remove();
            else { restoreDrop(drop, snapshot); replaced = true; }
        }
        stage(event.getBlock(), null).confirm(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (event.getBlock().getType() != Material.DRAGON_EGG) return;
        byte[] snapshot = blockItem(event.getBlock());
        if (snapshot == null) return;
        // BlockDropItemEvent needs the snapshot later in the same call. Creative/no-drop breaks
        // also reach this confirmation, so their removed blocks do not leave a stale identity.
        BlockEdit edit = stage(event.getBlock(), snapshot);
        later(() -> {
            if (!event.isCancelled() && event.getBlock().getType() != Material.DRAGON_EGG) edit.remove();
            else edit.confirm(true);
        });
    }

    private void restoreDrop(Item drop, byte[] snapshot) {
        ItemStack restored = restoreItem(snapshot);
        drop.setItemStack(restored);
        writeIdentity(drop.getPersistentDataContainer(), identity(restored));
    }

    private ItemStack restoreItem(byte[] snapshot) {
        ItemStack restored = ItemStack.deserializeBytes(snapshot);
        if (identity(restored) == null) throw new IllegalArgumentException("Nieprawidłowy zapis jajka smoka");
        restored.setAmount(1);
        return restored;
    }

    private NamespacedKey blockKey(Block block) {
        // Local x/z keep the key stable in its own chunk, including negative world coordinates.
        return new NamespacedKey(plugin, "dragon_egg_block_" + (block.getX() & 15)
                + "_" + block.getY() + "_" + (block.getZ() & 15));
    }

    private byte[] blockItem(Block block) {
        return block.getChunk().getPersistentDataContainer().get(blockKey(block), PersistentDataType.BYTE_ARRAY);
    }

    private void blockItem(Block block, byte[] snapshot) {
        PersistentDataContainer data = block.getChunk().getPersistentDataContainer();
        if (snapshot == null) data.remove(blockKey(block));
        else data.set(blockKey(block), PersistentDataType.BYTE_ARRAY, snapshot);
    }

    private BlockEdit stage(Block block, byte[] snapshot) {
        BlockPosition position = new BlockPosition(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        BlockEdit edit = new BlockEdit(block, position, blockItem(block), snapshot);
        blockItem(block, snapshot);
        pendingEdits.put(position, edit);
        return edit;
    }

    /** A delayed confirmation cannot undo a later move or replacement at the same coordinate. */
    private final class BlockEdit {
        private final Block block;
        private final BlockPosition position;
        private final byte[] before, after;

        private BlockEdit(Block block, BlockPosition position, byte[] before, byte[] after) {
            this.block = block;
            this.position = position;
            this.before = before;
            this.after = after;
        }

        private boolean current() {
            if (pendingEdits.get(position) != this) return false;
            if (Arrays.equals(blockItem(block), after)) return true;
            pendingEdits.remove(position, this);
            return false;
        }

        void confirm(boolean success) {
            if (!current()) return;
            if (!success) blockItem(block, before);
            pendingEdits.remove(position, this);
        }

        void remove() {
            if (!current()) return;
            blockItem(block, null);
            pendingEdits.remove(position, this);
        }
    }

    private void later(Runnable confirmation) {
        confirmations.add(confirmation);
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (confirmations.remove(confirmation)) check(confirmation);
        });
    }

    private void check(Runnable confirmation) {
        try { confirmation.run(); }
        catch (RuntimeException ex) { log("Nie potwierdzono przeniesienia jajka smoka", ex); }
    }

    void close() {
        for (Runnable confirmation : List.copyOf(confirmations)) check(confirmation);
        confirmations.clear();
        pendingEdits.clear();
    }

    private void log(String message, Exception failure) {
        plugin.getLogger().log(Level.SEVERE, message, failure);
    }
}
