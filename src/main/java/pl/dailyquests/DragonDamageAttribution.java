package pl.dailyquests;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.RespawnAnchor;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.projectiles.ProjectileSource;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntSupplier;

/** Player evidence for dragon damage, including sources which do not retain a live player entity. */
final class DragonDamageAttribution implements Listener {
    record Attacker(UUID playerId, String name) { }

    private final NamespacedKey projectilePlayerId;
    private final NamespacedKey projectilePlayerName;
    private final IntSupplier currentTick;
    private final Map<BlockPosition, BlockUse> blockUses = new HashMap<>();
    private final Map<UUID, CrystalHit> crystalHits = new HashMap<>();
    private int evidenceTick;
    private boolean hasEvidenceTick;

    DragonDamageAttribution(DailyQuestsPlugin plugin) {
        this(plugin, Bukkit::getCurrentTick);
    }

    DragonDamageAttribution(DailyQuestsPlugin plugin, IntSupplier currentTick) {
        this.projectilePlayerId = new NamespacedKey(plugin, "dragon_projectile_player_id");
        this.projectilePlayerName = new NamespacedKey(plugin, "dragon_projectile_player_name");
        this.currentTick = currentTick;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onProjectileLaunch(ProjectileLaunchEvent event) {
        if (event.isCancelled()) return;
        Projectile projectile = event.getEntity();
        PersistentDataContainer data = projectile.getPersistentDataContainer();
        Attacker owner = projectile.getShooter() instanceof Player player ? player(player) : null;
        if (owner == null) {
            data.remove(projectilePlayerId);
            data.remove(projectilePlayerName);
        } else {
            data.set(projectilePlayerId, PersistentDataType.STRING, owner.playerId().toString());
            data.set(projectilePlayerName, PersistentDataType.STRING, owner.name());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        expireEvidence();
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.useInteractedBlock() == Event.Result.DENY) return;
        Block clicked = event.getClickedBlock();
        if (clicked == null || clicked.getWorld().getEnvironment() != World.Environment.THE_END) return;
        Player player = event.getPlayer();
        // Sneaking with either hand occupied normally bypasses block use, unless a plugin allows it explicitly.
        if (event.useInteractedBlock() != Event.Result.ALLOW && player.isSneaking()
                && (!empty(player.getInventory().getItemInMainHand()) || !empty(player.getInventory().getItemInOffHand()))) return;
        BlockData data = clicked.getBlockData();
        Block source;
        if (data instanceof Bed bed) {
            // Vanilla changes a clicked foot into the head position before exploding the bed.
            source = bed.getPart() == Bed.Part.HEAD ? clicked : clicked.getRelative(bed.getFacing());
            if (source == null || source.getType() != clicked.getType()
                    || !(source.getBlockData() instanceof Bed head) || head.getPart() != Bed.Part.HEAD
                    || head.getFacing() != bed.getFacing()) return;
        } else if (data instanceof RespawnAnchor anchor) {
            if (anchor.getCharges() <= 0) return;
            boolean canCharge = anchor.getCharges() < anchor.getMaximumCharges();
            if (canCharge && material(event.getItem()) == Material.GLOWSTONE) return;
            // The main-hand call passes to an off-hand glowstone charge instead of exploding.
            if (canCharge && event.getHand() == EquipmentSlot.HAND
                    && material(player.getInventory().getItemInOffHand()) == Material.GLOWSTONE) return;
            source = clicked;
        } else {
            return;
        }
        Attacker attacker = player(player);
        if (attacker != null) blockUses.put(position(source), new BlockUse(attacker, event));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCrystalDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof EnderCrystal crystal)) return;
        expireEvidence();
        if (event.isCancelled()) return;
        Attacker attacker = attacker(event);
        if (attacker == null) crystalHits.remove(crystal.getUniqueId());
        else crystalHits.put(crystal.getUniqueId(), new CrystalHit(attacker, event));
    }

    Attacker attacker(EntityDamageEvent event) {
        if (event.isCancelled()) return null;
        expireEvidence();
        DamageSource source = event.getDamageSource();
        Entity direct = source == null ? null : source.getDirectEntity();
        Entity eventDamager = event instanceof EntityDamageByEntityEvent hit ? hit.getDamager() : null;
        // Vanilla's healing-crystal backlash may select a nearby player as its causing entity.
        // Require the actual crystal hit rather than accepting that proximity-based fallback.
        if (direct instanceof EnderCrystal crystal) return crystalAttacker(crystal);
        if (eventDamager instanceof EnderCrystal crystal) return crystalAttacker(crystal);
        Entity cause = source == null ? null : source.getCausingEntity();
        Attacker attacker = entityAttacker(cause, 0);
        if (attacker != null) return attacker;
        // An explicit different non-player owner outranks a projectile's potentially stale metadata.
        if (cause != null && cause != direct && cause != eventDamager) return null;
        attacker = entityAttacker(direct, 0);
        if (attacker != null) return attacker;
        attacker = entityAttacker(eventDamager, 0);
        return attacker != null ? attacker : blockAttacker(event, source);
    }

    private Attacker entityAttacker(Entity entity, int depth) {
        if (entity instanceof Player player) return player(player);
        if (depth >= 3) return null;
        if (entity instanceof TNTPrimed tnt) return entityAttacker(tnt.getSource(), depth + 1);
        if (entity instanceof EnderCrystal crystal) return crystalAttacker(crystal);
        if (!(entity instanceof Projectile projectile)) return null;
        ProjectileSource shooter = projectile.getShooter();
        if (shooter instanceof Player player) return player(player);
        if (shooter != null) return null; // Ownership changed to a mob/dispenser; old player metadata is stale.
        PersistentDataContainer data = projectile.getPersistentDataContainer();
        try {
            String id = data.get(projectilePlayerId, PersistentDataType.STRING);
            String name = data.get(projectilePlayerName, PersistentDataType.STRING);
            if (id == null || name == null || name.isBlank()) return null;
            UUID playerId = UUID.fromString(id);
            // A bare owner UUID is not proof of a player, but it can verify our recorded player launch.
            if (!playerId.equals(projectile.getOwnerUniqueId())) return null;
            return new Attacker(playerId, name);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private Attacker crystalAttacker(EnderCrystal crystal) {
        CrystalHit hit = crystalHits.get(crystal.getUniqueId());
        return hit == null || hit.event().isCancelled() ? null : hit.attacker();
    }

    private Attacker blockAttacker(EntityDamageEvent event, DamageSource source) {
        if (event.getCause() != EntityDamageEvent.DamageCause.BLOCK_EXPLOSION) return null;
        BlockPosition location = null;
        if (event instanceof EntityDamageByBlockEvent explosion) {
            BlockState snapshot = explosion.getDamagerBlockState();
            if (snapshot != null) {
                if (!(snapshot.getBlockData() instanceof Bed) && !(snapshot.getBlockData() instanceof RespawnAnchor)) return null;
                location = new BlockPosition(snapshot.getWorld().getUID(), snapshot.getX(), snapshot.getY(), snapshot.getZ());
            }
            Block block = explosion.getDamager();
            if (block != null) {
                BlockPosition directBlock = position(block);
                if (location != null && !location.equals(directBlock)) return null;
                location = directBlock;
            }
        }
        Location damageLocation = source == null ? null : source.getDamageLocation();
        if (damageLocation != null) {
            World world = damageLocation.getWorld() == null ? event.getEntity().getWorld() : damageLocation.getWorld();
            BlockPosition sourcePosition = new BlockPosition(world.getUID(), damageLocation.getBlockX(),
                    damageLocation.getBlockY(), damageLocation.getBlockZ());
            if (location != null && !location.equals(sourcePosition)) return null;
            location = sourcePosition;
        }
        BlockUse use = location == null ? null : blockUses.get(location);
        return use == null || use.event().useInteractedBlock() == Event.Result.DENY ? null : use.attacker();
    }

    private void expireEvidence() {
        int tick = currentTick.getAsInt();
        if (!hasEvidenceTick || evidenceTick != tick) {
            blockUses.clear();
            crystalHits.clear();
            evidenceTick = tick;
            hasEvidenceTick = true;
        }
    }

    private static Attacker player(Player player) {
        UUID id = player.getUniqueId();
        String name = player.getName();
        return id == null || name == null || name.isBlank() ? null : new Attacker(id, name);
    }

    private static BlockPosition position(Block block) {
        return new BlockPosition(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
    }

    private static Material material(ItemStack item) {
        return item == null ? Material.AIR : item.getType();
    }

    private static boolean empty(ItemStack item) {
        return material(item).isAir();
    }

    private record BlockPosition(UUID world, int x, int y, int z) { }
    private record BlockUse(Attacker attacker, PlayerInteractEvent event) { }
    private record CrystalHit(Attacker attacker, EntityDamageEvent event) { }
}
