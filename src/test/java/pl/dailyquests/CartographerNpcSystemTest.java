package pl.dailyquests;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.block.DoubleChest;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapCursorCollection;
import org.bukkit.map.MapView;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CartographerNpcSystemTest {
    private static final UUID OWNER = UUID.fromString("11111111-2222-3333-4444-555555555555");
    @TempDir Path directory;
    private Connection db;
    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<io.papermc.paper.registry.RegistryAccess> registryAccess;
    private CartographerNpcSystem system;
    private NamespacedKey idKey, ownerKey, npcKey;
    private Chest treasure;
    private Inventory treasureInventory;
    private Block treasureBlock;
    private Player owner;
    private World world;
    private PersistentDataContainer treasureData;
    private final AtomicReference<String> treasureId = new AtomicReference<>("map-one");
    private final AtomicReference<String> treasureOwner = new AtomicReference<>(OWNER.toString());

    @BeforeEach void setUp() throws Exception {
        registryAccess = PaperRegistryFixture.open();
        db = DriverManager.getConnection("jdbc:sqlite::memory:");
        DailyQuestsPlugin plugin = mock(DailyQuestsPlugin.class);
        when(plugin.database()).thenReturn(db);
        when(plugin.namespace()).thenReturn("dailyquests");
        when(plugin.getDataFolder()).thenReturn(directory.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("cartographer-test"));
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getScheduler).thenReturn(mock(BukkitScheduler.class));
        system = new CartographerNpcSystem(plugin, mock(CrateSystem.class));
        idKey = new NamespacedKey(plugin, "dq_treasure_id");
        ownerKey = new NamespacedKey(plugin, "dq_treasure_owner");
        npcKey = new NamespacedKey(plugin, "cartographer_npc");
        world = mock(World.class);
        when(world.getName()).thenReturn("world");
        owner = mock(Player.class);
        when(owner.getUniqueId()).thenReturn(OWNER);
        when(owner.getLocation()).thenReturn(new Location(world, 10, 64, 20));
        when(owner.getInventory()).thenReturn(mock(PlayerInventory.class));
        treasure = mock(Chest.class);
        treasureBlock = mock(Block.class);
        when(treasureBlock.getState()).thenReturn(treasure);
        when(treasure.getBlock()).thenReturn(treasureBlock);
        when(treasure.getWorld()).thenReturn(world);
        when(treasure.getX()).thenReturn(10);
        when(treasure.getY()).thenReturn(64);
        when(treasure.getZ()).thenReturn(20);
        when(treasure.update(false, false)).thenReturn(true);
        treasureInventory = mock(Inventory.class);
        when(treasureInventory.getHolder()).thenReturn(treasure);
        when(treasure.getInventory()).thenReturn(treasureInventory);
        when(treasure.getBlockInventory()).thenReturn(treasureInventory);
        treasureData = mock(PersistentDataContainer.class);
        when(treasure.getPersistentDataContainer()).thenReturn(treasureData);
        when(treasureData.get(idKey, PersistentDataType.STRING)).thenAnswer(ignored -> treasureId.get());
        when(treasureData.get(ownerKey, PersistentDataType.STRING)).thenAnswer(ignored -> treasureOwner.get());
        doAnswer(ignored -> { treasureId.set(null); return null; }).when(treasureData).remove(idKey);
        doAnswer(ignored -> { treasureOwner.set(null); return null; }).when(treasureData).remove(ownerKey);
        doAnswer(call -> { treasureOwner.set(call.getArgument(2)); return null; })
                .when(treasureData).set(eq(ownerKey), eq(PersistentDataType.STRING), anyString());
        execute("INSERT INTO dq_treasure_maps(map_id,owner_uuid,world,x,y,z,tier,created_at) VALUES('map-one','"
                + OWNER + "','world',10,64,20,'COMMON',1)");
    }

    @AfterEach void tearDown() throws Exception {
        if (bukkit != null) bukkit.close();
        if (registryAccess != null) registryAccess.close();
        if (db != null) db.close();
    }

    @Test void hopperCannotExtractThroughAnAdjacentOrdinaryHalfOfDoubleChest() {
        Inventory joined = doubleInventory();
        InventoryMoveItemEvent event = mock(InventoryMoveItemEvent.class);
        when(event.getSource()).thenReturn(joined);
        when(event.getDestination()).thenReturn(mock(Inventory.class));
        system.onTreasureMove(event);
        verify(event).setCancelled(true);
    }

    @Test void hopperCannotInsertThroughDoubleChestEither() {
        Inventory joined = doubleInventory();
        InventoryMoveItemEvent event = mock(InventoryMoveItemEvent.class);
        when(event.getSource()).thenReturn(mock(Inventory.class));
        when(event.getDestination()).thenReturn(joined);
        system.onTreasureMove(event);
        verify(event).setCancelled(true);
    }

    @Test void anotherPlayerCannotOpenTheUntaggedHalfOfExistingDoubleChest() {
        Inventory joined = doubleInventory();
        InventoryOpenEvent event = mock(InventoryOpenEvent.class);
        Player thief = mock(Player.class);
        when(thief.getUniqueId()).thenReturn(UUID.randomUUID());
        when(event.getPlayer()).thenReturn(thief);
        when(event.getInventory()).thenReturn(joined);
        system.onTreasureOpen(event);
        verify(event).setCancelled(true);
        assertEquals(0, scalar("SELECT discovered FROM dq_treasure_maps"));
    }

    @Test void ownerCanOpenDoubleChestAndSuccessfulOpenMarksMapDiscovered() {
        Inventory joined = doubleInventory();
        InventoryOpenEvent event = mock(InventoryOpenEvent.class);
        when(event.getPlayer()).thenReturn(owner);
        when(event.getInventory()).thenReturn(joined);
        system.onTreasureOpen(event);
        verify(event, never()).setCancelled(true);
        system.onTreasureOpened(event);
        assertEquals(1, scalar("SELECT discovered FROM dq_treasure_maps"));
    }

    @Test void closingAnEmptyProtectedHalfOfDoubleChestCompletesOnlyItsMap() {
        Inventory joined = doubleInventory();
        InventoryCloseEvent event = mock(InventoryCloseEvent.class);
        when(event.getPlayer()).thenReturn(owner);
        when(event.getInventory()).thenReturn(joined);
        when(treasureInventory.isEmpty()).thenReturn(true);
        system.onTreasureClose(event);
        assertEquals(1, scalar("SELECT claimed FROM dq_treasure_maps"));
        verify(treasureBlock).setType(Material.AIR, false);
    }

    @Test void anotherPlayerCannotFinishOrRemoveAnEmptyTreasure() {
        InventoryCloseEvent event = mock(InventoryCloseEvent.class);
        Player other = mock(Player.class);
        when(other.getUniqueId()).thenReturn(UUID.randomUUID());
        when(event.getPlayer()).thenReturn(other);
        when(event.getInventory()).thenReturn(treasureInventory);
        when(treasureInventory.isEmpty()).thenReturn(true);
        system.onTreasureClose(event);
        assertEquals(0, scalar("SELECT claimed FROM dq_treasure_maps"));
        verify(treasureBlock, never()).setType(any(Material.class), anyBoolean());
    }

    @Test void deliberateAdminClearLeavesLootAndUnlocksThePhysicalChest() throws Exception {
        assertEquals(1, system.clearActiveMaps());
        BlockBreakEvent event = mock(BlockBreakEvent.class);
        when(event.getBlock()).thenReturn(treasureBlock);
        system.onTreasureBreak(event);
        verify(event, never()).setCancelled(true);
        verify(treasureInventory, never()).clear();
        verify(treasureBlock, never()).setType(any(Material.class), anyBoolean());
        assertNull(treasureId.get());
        assertNull(treasureOwner.get());
    }

    @Test void databaseFailureKeepsTreasureProtected() throws Exception {
        execute("DROP TABLE dq_treasure_maps");
        BlockBreakEvent event = mock(BlockBreakEvent.class);
        when(event.getBlock()).thenReturn(treasureBlock);
        when(event.getPlayer()).thenReturn(owner);
        system.onTreasureBreak(event);
        verify(event).setCancelled(true);
        assertEquals("map-one", treasureId.get());
    }

    @Test void adminClearUpdatesFreshBlockStateWithoutRestoringOldHolderInventory() throws Exception {
        Chest current = mock(Chest.class);
        PersistentDataContainer currentData = mock(PersistentDataContainer.class);
        when(current.getPersistentDataContainer()).thenReturn(currentData);
        when(currentData.get(idKey, PersistentDataType.STRING)).thenReturn("map-one");
        when(current.update(false, false)).thenReturn(true);
        when(treasureBlock.getState()).thenReturn(current);
        system.clearActiveMaps();
        InventoryMoveItemEvent event = mock(InventoryMoveItemEvent.class);
        when(event.getSource()).thenReturn(treasureInventory);
        when(event.getDestination()).thenReturn(mock(Inventory.class));

        system.onTreasureMove(event);

        verify(current).update(false, false);
        verify(treasure, never()).update(anyBoolean(), anyBoolean());
        verify(event, never()).setCancelled(true);
    }

    @Test void missingOwnerTagIsRecoveredFromDatabaseInsteadOfUnlockingLoot() {
        treasureOwner.set(null);
        InventoryOpenEvent event = mock(InventoryOpenEvent.class);
        when(event.getPlayer()).thenReturn(owner);
        when(event.getInventory()).thenReturn(treasureInventory);
        system.onTreasureOpen(event);
        assertEquals(OWNER.toString(), treasureOwner.get());
        verify(event, never()).setCancelled(true);
    }

    @Test void worldBorderChecksTheCenterOfTheActualChestBlock() {
        WorldBorder border = mock(WorldBorder.class);
        when(world.getWorldBorder()).thenReturn(border);
        when(border.isInside(any(Location.class))).thenAnswer(call -> {
            Location location = call.getArgument(0);
            return location.getX() >= -10 && location.getX() < 10;
        });
        assertTrue(CartographerNpcSystem.insideBorder(world, 9, 0));
        assertFalse(CartographerNpcSystem.insideBorder(world, 10, 0));
        assertTrue(CartographerNpcSystem.insideBorder(world, -10, 0));
        assertFalse(CartographerNpcSystem.insideBorder(world, -11, 0));
    }

    @Test void nonContextualMarkerIsNotDuplicatedForEveryViewer() {
        CartographerNpcSystem.TreasureMarkerRenderer renderer = new CartographerNpcSystem.TreasureMarkerRenderer();
        MapCursorCollection cursors = new MapCursorCollection();
        MapCanvas canvas = mock(MapCanvas.class);
        when(canvas.getCursors()).thenReturn(cursors);
        renderer.render(mock(MapView.class), canvas, owner);
        renderer.render(mock(MapView.class), canvas, mock(Player.class));
        assertEquals(1, cursors.size());
    }

    @Test void mountingNpcAsVehicleIsCancelledAsWellAsNpcEnteringVehicle() {
        Entity mount = mock(Entity.class);
        Entity rider = mock(Entity.class);
        PersistentDataContainer mountData = mock(PersistentDataContainer.class);
        when(mount.getPersistentDataContainer()).thenReturn(mountData);
        when(mountData.has(npcKey, PersistentDataType.BYTE)).thenReturn(true);
        when(rider.getPersistentDataContainer()).thenReturn(mock(PersistentDataContainer.class));
        EntityMountEvent event = mock(EntityMountEvent.class);
        when(event.getEntity()).thenReturn(rider);
        when(event.getMount()).thenReturn(mount);
        system.onNpcMount(event);
        verify(event).setCancelled(true);
    }

    private Inventory doubleInventory() {
        Chest ordinary = mock(Chest.class);
        when(ordinary.getPersistentDataContainer()).thenReturn(mock(PersistentDataContainer.class));
        DoubleChest holder = mock(DoubleChest.class);
        when(holder.getLeftSide()).thenReturn(ordinary);
        when(holder.getRightSide()).thenReturn(treasure);
        Inventory inventory = mock(Inventory.class);
        when(inventory.getHolder()).thenReturn(holder);
        return inventory;
    }

    private void execute(String sql) throws Exception {
        try (Statement statement = db.createStatement()) { statement.executeUpdate(sql); }
    }

    private int scalar(String sql) {
        try (Statement statement = db.createStatement(); ResultSet result = statement.executeQuery(sql)) {
            assertTrue(result.next());
            return result.getInt(1);
        } catch (Exception ex) { throw new AssertionError(ex); }
    }
}
