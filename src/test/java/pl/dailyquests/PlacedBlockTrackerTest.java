package pl.dailyquests;

import org.bukkit.ExplosionResult;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.entity.FallingBlock;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class PlacedBlockTrackerTest {
    private static final UUID WORLD_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private Connection db;
    private PlacedBlockTracker tracker;
    private World world;
    private Logger logger;

    @BeforeEach void connect() throws SQLException {
        db = DriverManager.getConnection("jdbc:sqlite::memory:");
        execute("CREATE TABLE placed_wood_blocks(world TEXT,x INTEGER,y INTEGER,z INTEGER,material TEXT,PRIMARY KEY(world,x,y,z))");
        logger = Logger.getAnonymousLogger();
        logger.setLevel(Level.OFF);
        tracker = new PlacedBlockTracker(db, logger, material -> material == Material.OAK_LOG);
        world = mock(World.class);
        when(world.getUID()).thenReturn(WORLD_ID);
    }

    @AfterEach void close() throws SQLException { db.close(); }

    @Test void movesWholeChainWithoutOverwritingAnotherSourcesMarker() throws SQLException {
        tracker.mark(pos(1), "OAK_LOG");
        tracker.mark(pos(2), "IRON_ORE");

        assertTrue(tracker.move(List.of(pos(1), pos(2)), 1, 0, 0));

        assertEquals(Map.of(2, "OAK_LOG", 3, "IRON_ORE"), markers());
        assertTrue(db.getAutoCommit());
    }

    @Test void unmarkedNaturalBlocksStayUnmarkedInMixedChainAndRetraction() throws SQLException {
        tracker.mark(pos(1), "OAK_LOG");
        tracker.mark(pos(3), "GOLD_ORE");

        assertTrue(tracker.move(List.of(pos(1), pos(2), pos(3)), 1, 0, 0));
        assertEquals(Map.of(2, "OAK_LOG", 4, "GOLD_ORE"), markers());
        assertTrue(tracker.move(List.of(pos(4), pos(3), pos(2)), -1, 0, 0));
        assertEquals(Map.of(1, "OAK_LOG", 3, "GOLD_ORE"), markers());
    }

    @Test void failedMoveRollsBackChainAndProtectsVanillaDestinationInMemory() throws SQLException {
        tracker.mark(pos(1), "OAK_LOG");
        tracker.mark(pos(2), "IRON_ORE");
        execute("CREATE TRIGGER reject_destination BEFORE INSERT ON placed_wood_blocks WHEN NEW.x=3 BEGIN SELECT RAISE(FAIL,'destination unavailable'); END");

        assertFalse(tracker.move(List.of(pos(1), pos(2)), 1, 0, 0));

        assertEquals(Map.of(1, "OAK_LOG", 2, "IRON_ORE"), markers());
        assertTrue(db.getAutoCommit());
        execute("DROP TRIGGER reject_destination");
        assertTrue(tracker.consume(pos(3)), "Vanilla piston still moves despite failed SQL; its destination stays protected");
        assertFalse(tracker.consume(pos(3)));
    }

    @Test void consumptionUsesCoordinatesInsteadOfTheOldMaterial() {
        tracker.mark(pos(1), "OAK_LOG");
        Block stripped = block(1);
        when(stripped.getType()).thenReturn(Material.STRIPPED_OAK_LOG);

        assertTrue(tracker.consume(stripped.getLocation()));
        assertFalse(tracker.consume(stripped.getLocation()));
    }

    @Test void retractEventDirectionIsAlreadyTheMovementDirection() throws SQLException {
        tracker.mark(pos(3), "OAK_LOG");
        BlockPistonRetractEvent event = new BlockPistonRetractEvent(block(1), List.of(block(3)), BlockFace.WEST);

        tracker.onRetract(event);

        assertFalse(event.isCancelled());
        assertEquals(Map.of(2, "OAK_LOG"), markers());
    }

    @Test void cancelledPistonDoesNotMoveMarkers() throws SQLException {
        tracker.mark(pos(1), "OAK_LOG");
        BlockPistonExtendEvent event = new BlockPistonExtendEvent(block(0), List.of(block(1)), BlockFace.EAST);
        event.setCancelled(true);

        tracker.onExtend(event);

        assertEquals(Map.of(1, "OAK_LOG"), markers());
        verify(world, never()).getBlockAt(any(Location.class));
    }

    @Test void explosionThatKeepsBlocksAlsoKeepsTheirMarkers() throws SQLException {
        tracker.mark(pos(1), "OAK_LOG");
        EntityExplodeEvent event = mock(EntityExplodeEvent.class);
        Block affected = block(1);
        when(event.blockList()).thenReturn(List.of(affected));
        when(event.getExplosionResult()).thenReturn(ExplosionResult.KEEP);

        tracker.onEntityExplosion(event);
        assertEquals(Map.of(1, "OAK_LOG"), markers());

        when(event.getExplosionResult()).thenReturn(ExplosionResult.DESTROY);
        tracker.onEntityExplosion(event);
        assertTrue(markers().isEmpty());
        verify(event, never()).setCancelled(anyBoolean());
    }

    @Test void materialTransformationKeepsMarkerUntilBlockActuallyDisappears() throws SQLException {
        tracker.mark(pos(1), "COPPER_BLOCK");
        BlockState next = mock(BlockState.class);
        // Paper's Material.isAir requires a live block registry; supply the resulting block shape here.
        Material solid = mock(Material.class), air = mock(Material.class);
        when(air.isAir()).thenReturn(true);
        when(next.getType()).thenReturn(solid);
        BlockFadeEvent event = new BlockFadeEvent(block(1), next);

        tracker.onFade(event);
        assertEquals(Map.of(1, "COPPER_BLOCK"), markers());

        when(next.getType()).thenReturn(air);
        tracker.onFade(event);
        assertTrue(markers().isEmpty());
    }

    @Test void fallingBlockCarriesProvenanceToItsLandingPosition() throws SQLException {
        tracker.mark(pos(2), "SAND");
        FallingBlock entity = mock(FallingBlock.class);
        PersistentDataContainer data = mock(PersistentDataContainer.class);
        when(entity.getPersistentDataContainer()).thenReturn(data);
        AtomicBoolean carried = new AtomicBoolean();
        doAnswer(invocation -> { carried.set(true); return null; }).when(data)
                .set(any(NamespacedKey.class), eq(PersistentDataType.BYTE), eq((byte) 1));
        when(data.has(any(NamespacedKey.class), eq(PersistentDataType.BYTE))).thenAnswer(invocation -> carried.get());
        doAnswer(invocation -> { carried.set(false); return null; }).when(data).remove(any(NamespacedKey.class));
        EntityChangeBlockEvent takeoff = mock(EntityChangeBlockEvent.class);
        Block source = block(2), destination = block(5);
        Material air = mock(Material.class), sand = mock(Material.class);
        when(air.isAir()).thenReturn(true);
        when(sand.name()).thenReturn("SAND");
        when(takeoff.getEntity()).thenReturn(entity);
        when(takeoff.getBlock()).thenReturn(source);
        when(takeoff.getTo()).thenReturn(air);

        tracker.onCarriedBlock(takeoff);
        assertTrue(carried.get());
        assertTrue(markers().isEmpty());

        EntityChangeBlockEvent landing = mock(EntityChangeBlockEvent.class);
        when(landing.getEntity()).thenReturn(entity);
        when(landing.getBlock()).thenReturn(destination);
        when(landing.getTo()).thenReturn(sand);
        tracker.onCarriedBlock(landing);

        assertFalse(carried.get());
        assertEquals(Map.of(5, "SAND"), markers());
    }

    @Test void failedPlaceWriteStillPreventsCountingThatBlock() throws SQLException {
        execute("CREATE TRIGGER reject_place BEFORE INSERT ON placed_wood_blocks BEGIN SELECT RAISE(FAIL,'disk unavailable'); END");
        assertFalse(tracker.mark(pos(1), "OAK_LOG"));
        execute("DROP TRIGGER reject_place");

        assertTrue(tracker.consume(pos(1)));
        assertFalse(tracker.consume(pos(1)));
    }

    @Test void normalProvenanceSurvivesRecreatingTracker() {
        assertTrue(tracker.mark(pos(1), "OAK_LOG"));
        PlacedBlockTracker restarted = new PlacedBlockTracker(db, logger, material -> true);
        assertTrue(restarted.consume(pos(1)));
    }

    private PlacedBlockTracker.Position pos(int x) { return new PlacedBlockTracker.Position(WORLD_ID.toString(), x, 64, 0); }

    private Block block(int x) {
        Block block = mock(Block.class);
        when(block.getLocation()).thenReturn(new Location(world, x, 64, 0));
        return block;
    }

    private Map<Integer, String> markers() throws SQLException {
        Map<Integer, String> result = new LinkedHashMap<>();
        try (Statement query = db.createStatement(); ResultSet rows = query.executeQuery("SELECT x,material FROM placed_wood_blocks ORDER BY x")) {
            while (rows.next()) result.put(rows.getInt(1), rows.getString(2));
        }
        return result;
    }

    private void execute(String sql) throws SQLException {
        try (Statement statement = db.createStatement()) { statement.executeUpdate(sql); }
    }
}
