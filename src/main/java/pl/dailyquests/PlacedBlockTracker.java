package pl.dailyquests;

import org.bukkit.ExplosionResult;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Enderman;
import org.bukkit.entity.FallingBlock;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.persistence.PersistentDataType;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.logging.Logger;

/** Tracks player-placed provenance, independent of stripping/oxidation/material transformations. */
final class PlacedBlockTracker implements Listener {
    private static final NamespacedKey CARRIED_MARKER = NamespacedKey.fromString("dailyquests:placed_mining_block");
    record Position(String world, int x, int y, int z) {
        static Position at(Location location) {
            if (location.getWorld() == null) throw new IllegalArgumentException("Pozycja bloku bez świata");
            return new Position(location.getWorld().getUID().toString(), location.getBlockX(), location.getBlockY(), location.getBlockZ());
        }
        Position shift(int dx, int dy, int dz) { return new Position(world, x + dx, y + dy, z + dz); }
    }

    private final Connection db;
    private final Logger logger;
    private final Predicate<Material> protectedMaterial;
    // Keep a conservative live-session fallback if the database cannot follow a world mutation.
    private final Map<Position, String> pending = new HashMap<>();

    PlacedBlockTracker(Connection db, Logger logger, Predicate<Material> protectedMaterial) {
        this.db = db;
        this.logger = logger;
        this.protectedMaterial = protectedMaterial;
    }

    boolean mark(Location location, Material material) { return mark(Position.at(location), material.name()); }

    boolean mark(Position position, String material) {
        try {
            requireAutoCommit();
            try (PreparedStatement insert = db.prepareStatement(
                    "INSERT INTO placed_wood_blocks(world,x,y,z,material) VALUES(?,?,?,?,?) "
                            + "ON CONFLICT(world,x,y,z) DO UPDATE SET material=excluded.material")) {
                bind(insert, 1, position);
                insert.setString(5, material);
                insert.executeUpdate();
            }
            pending.remove(position);
            return true;
        } catch (SQLException ex) {
            pending.put(position, material);
            logger.warning("Nie zapisano pochodzenia postawionego bloku: " + ex.getMessage());
            return false;
        }
    }

    /** Call once for every uncancelled player break, before filtering the player's game mode. */
    boolean consume(Location location) { return consume(Position.at(location)); }

    boolean consume(Position position) {
        boolean remembered = pending.remove(position) != null;
        try {
            requireAutoCommit();
            try (PreparedStatement delete = db.prepareStatement("DELETE FROM placed_wood_blocks WHERE world=? AND x=? AND y=? AND z=?")) {
                bind(delete, 1, position);
                return delete.executeUpdate() > 0 || remembered;
            }
        } catch (SQLException ex) {
            logger.warning("Nie sprawdzono pochodzenia bloku; pominięto postęp wydobycia: " + ex.getMessage());
            return true;
        }
    }

    /** Snapshots the whole piston chain before clearing sources and destinations. */
    boolean move(Collection<Position> positions, int dx, int dy, int dz) {
        Set<Position> sources = new LinkedHashSet<>(positions);
        if (sources.isEmpty() || (dx == 0 && dy == 0 && dz == 0)) return true;
        Set<Position> affected = new LinkedHashSet<>(sources);
        for (Position source : sources) affected.add(source.shift(dx, dy, dz));
        boolean transaction = false;
        boolean transactionFinished = false;
        try {
            requireAutoCommit();
            db.setAutoCommit(false);
            transaction = true;
            Map<Position, String> marked = new LinkedHashMap<>();
            try (PreparedStatement query = db.prepareStatement("SELECT material FROM placed_wood_blocks WHERE world=? AND x=? AND y=? AND z=?")) {
                for (Position source : sources) {
                    bind(query, 1, source);
                    try (ResultSet rows = query.executeQuery()) {
                        if (rows.next()) marked.put(source, rows.getString(1));
                    }
                    if (pending.containsKey(source)) marked.put(source, pending.get(source));
                }
            }
            if (!marked.isEmpty()) {
                deletePositions(affected);
                try (PreparedStatement insert = db.prepareStatement("INSERT INTO placed_wood_blocks(world,x,y,z,material) VALUES(?,?,?,?,?)")) {
                    for (Map.Entry<Position, String> marker : marked.entrySet()) {
                        bind(insert, 1, marker.getKey().shift(dx, dy, dz));
                        insert.setString(5, marker.getValue());
                        insert.addBatch();
                    }
                    insert.executeBatch();
                }
            }
            db.commit();
            transactionFinished = true;
            affected.forEach(pending::remove);
            return true;
        } catch (SQLException ex) {
            if (transaction) transactionFinished = rollback(ex);
            // Piston movement remains vanilla. Refuse rewards at any possibly moved location
            // until its provenance can be consumed; do not make a failed SQL write an exploit.
            for (Position position : affected) pending.putIfAbsent(position, "UNKNOWN");
            logger.warning("Nie zapisano ruchu tłoka; zachowano ochronę bloków w pamięci: " + ex.getMessage());
            return false;
        } finally {
            if (transactionFinished) finishTransaction();
        }
    }

    private void clear(Collection<Position> positions) {
        if (positions.isEmpty()) return;
        boolean transaction = false;
        boolean transactionFinished = false;
        try {
            requireAutoCommit();
            db.setAutoCommit(false);
            transaction = true;
            deletePositions(positions);
            db.commit();
            transactionFinished = true;
            positions.forEach(pending::remove);
        } catch (SQLException ex) {
            if (transaction) transactionFinished = rollback(ex);
            logger.warning("Nie usunięto starych znaczników bloków: " + ex.getMessage());
        } finally {
            if (transactionFinished) finishTransaction();
        }
    }

    private void deletePositions(Collection<Position> positions) throws SQLException {
        try (PreparedStatement delete = db.prepareStatement("DELETE FROM placed_wood_blocks WHERE world=? AND x=? AND y=? AND z=?")) {
            for (Position position : positions) { bind(delete, 1, position); delete.addBatch(); }
            delete.executeBatch();
        }
    }

    private static void bind(PreparedStatement statement, int first, Position position) throws SQLException {
        statement.setString(first, position.world());
        statement.setInt(first + 1, position.x());
        statement.setInt(first + 2, position.y());
        statement.setInt(first + 3, position.z());
    }

    private void requireAutoCommit() throws SQLException {
        if (!db.getAutoCommit()) throw new SQLException("Niezakończona transakcja przed śledzeniem bloków");
    }

    private boolean rollback(SQLException original) {
        try { db.rollback(); return true; }
        catch (SQLException ex) { original.addSuppressed(ex); return false; }
    }

    private void finishTransaction() {
        try { db.setAutoCommit(true); } catch (SQLException ex) {
            logger.severe("Nie udało się zakończyć transakcji pochodzenia bloków: " + ex.getMessage());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (event.isCancelled()) return;
        if (event instanceof BlockMultiPlaceEvent multi) {
            for (BlockState replaced : multi.getReplacedBlockStates()) trackPlacedBlock(replaced.getBlock());
        } else trackPlacedBlock(event.getBlockPlaced());
    }

    private void trackPlacedBlock(Block block) {
        if (protectedMaterial.test(block.getType())) mark(block.getLocation(), block.getType());
        else clear(List.of(Position.at(block.getLocation())));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onExtend(BlockPistonExtendEvent event) {
        if (!event.isCancelled()) moveBlocks(event.getBlocks(), event.getDirection());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onRetract(BlockPistonRetractEvent event) {
        // The API direction is already the movement direction for the supplied moved blocks.
        if (!event.isCancelled()) moveBlocks(event.getBlocks(), event.getDirection());
    }

    private void moveBlocks(List<Block> blocks, BlockFace direction) {
        List<Position> sources = new ArrayList<>(blocks.size());
        for (Block block : blocks) sources.add(Position.at(block.getLocation()));
        move(sources, direction.getModX(), direction.getModY(), direction.getModZ());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplosion(EntityExplodeEvent event) {
        if (!event.isCancelled() && destroysBlocks(event.getExplosionResult())) clearBlocks(event.blockList());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplosion(BlockExplodeEvent event) {
        if (event.isCancelled() || !destroysBlocks(event.getExplosionResult())) return;
        List<Block> blocks = new ArrayList<>(event.blockList());
        blocks.add(event.getBlock());
        clearBlocks(blocks);
    }

    private boolean destroysBlocks(ExplosionResult result) {
        return result == ExplosionResult.DESTROY || result == ExplosionResult.DESTROY_WITH_DECAY;
    }

    private void clearBlocks(List<Block> blocks) {
        List<Position> positions = new ArrayList<>(blocks.size());
        for (Block block : blocks) positions.add(Position.at(block.getLocation()));
        clear(positions);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFade(BlockFadeEvent event) {
        if (event.isCancelled()) return;
        Material result = event.getNewState().getType();
        // Redstone ore fading and other material changes retain their original provenance.
        if (result.isAir() || result == Material.WATER || result == Material.LAVA)
            clear(List.of(Position.at(event.getBlock().getLocation())));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent event) {
        if (!event.isCancelled()) clear(List.of(Position.at(event.getBlock().getLocation())));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDecay(LeavesDecayEvent event) {
        if (!event.isCancelled()) clear(List.of(Position.at(event.getBlock().getLocation())));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCarriedBlock(EntityChangeBlockEvent event) {
        if (event.isCancelled() || (!(event.getEntity() instanceof FallingBlock)
                && !(event.getEntity() instanceof Enderman))) return;
        if (event.getTo().isAir()) {
            if (consume(event.getBlock().getLocation()))
                event.getEntity().getPersistentDataContainer().set(CARRIED_MARKER, PersistentDataType.BYTE, (byte) 1);
            else event.getEntity().getPersistentDataContainer().remove(CARRIED_MARKER);
        } else if (event.getEntity().getPersistentDataContainer().has(CARRIED_MARKER, PersistentDataType.BYTE)) {
            mark(event.getBlock().getLocation(), event.getTo());
            event.getEntity().getPersistentDataContainer().remove(CARRIED_MARKER);
        }
    }
}
