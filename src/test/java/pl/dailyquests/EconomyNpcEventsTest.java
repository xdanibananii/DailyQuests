package pl.dailyquests;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.sql.*;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class EconomyNpcEventsTest {
    private static final UUID PLAYER = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final String DAY = "2026-12-13";
    @TempDir Path temp;
    private Connection db;
    private DailyQuestsPlugin plugin;
    private CrateSystem crates;
    private GerwantNpcSystem gerwant;
    private CrateNpcSystem keeper;
    private MockedStatic<Bukkit> bukkit;

    @BeforeEach void setup() throws SQLException {
        db = DriverManager.getConnection("jdbc:sqlite::memory:");
        plugin = mock(DailyQuestsPlugin.class);
        when(plugin.namespace()).thenReturn("dailyquests");
        when(plugin.getDataFolder()).thenReturn(temp.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("economy-events-test"));
        when(plugin.database()).thenReturn(db);
        when(plugin.questDay()).thenReturn(DAY);
        crates = mock(CrateSystem.class);
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
        gerwant = new GerwantNpcSystem(plugin, crates);
        keeper = new CrateNpcSystem(plugin, crates);
    }
    @AfterEach void close() throws SQLException { bukkit.close(); db.close(); }

    @Test void gerwantDoesNotCountCreativeKills() throws SQLException {
        insert("zombie_horde");
        gerwant.onMobKilled(death(EntityType.ZOMBIE, GameMode.CREATIVE));
        assertEquals(0, progress());
    }

    @Test void gerwantCountsRealSurvivalKillsOnlyForAssignedMob() throws SQLException {
        insert("zombie_horde");
        gerwant.onMobKilled(death(EntityType.SKELETON, GameMode.SURVIVAL));
        assertEquals(0, progress());
        gerwant.onMobKilled(death(EntityType.ZOMBIE, GameMode.SURVIVAL));
        assertEquals(1, progress());
    }

    @Test void disabledNetherPausesExistingContractWithoutErasingItsProgress() throws SQLException {
        insert("blaze_contract");
        gerwant.onMobKilled(death(EntityType.BLAZE, GameMode.SURVIVAL));
        assertEquals(0, progress());
        when(plugin.isDimensionEnabled("NETHER")).thenReturn(true);
        gerwant.onMobKilled(death(EntityType.BLAZE, GameMode.SURVIVAL));
        assertEquals(1, progress());
        when(plugin.isDimensionEnabled("NETHER")).thenReturn(false);
        gerwant.onMobKilled(death(EntityType.BLAZE, GameMode.SURVIVAL));
        assertEquals(1, progress());
    }

    @Test void gerwantAssignmentsDoNotIncludeDisabledNetherMobs() throws Exception {
        Player player = mock(Player.class); when(player.getUniqueId()).thenReturn(PLAYER);
        Method getContracts = GerwantNpcSystem.class.getDeclaredMethod("getContracts", Player.class, String.class);
        getContracts.setAccessible(true);
        for (int day = 1; day <= 20; day++) getContracts.invoke(gerwant, player, "2026-11-" + String.format("%02d", day));
        try (Statement query = db.createStatement(); ResultSet result = query.executeQuery(
                "SELECT COUNT(*) FROM gerwant_contracts WHERE contract_id IN ('blaze_contract','hoglin_hunt','piglin_patrol')")) {
            assertTrue(result.next()); assertEquals(0, result.getInt(1));
        }
    }

    @Test void offHandInteractionIsCancelledWithoutOpeningCrateMenu() {
        Villager npc = mock(Villager.class); tag(npc, true);
        PlayerInteractEntityEvent event = mock(PlayerInteractEntityEvent.class);
        when(event.getRightClicked()).thenReturn(npc); when(event.getHand()).thenReturn(EquipmentSlot.OFF_HAND);
        keeper.onInteract(event);
        verify(event).setCancelled(true);
        verifyNoInteractions(crates);
    }

    @Test void bothNpcsCannotBecomePassengersOrMounts() {
        for (boolean npcIsPassenger : new boolean[] {true, false}) {
            Entity passenger = mock(Entity.class), mount = mock(Entity.class);
            tag(passenger, npcIsPassenger); tag(mount, !npcIsPassenger);
            EntityMountEvent crateEvent = mock(EntityMountEvent.class);
            when(crateEvent.getEntity()).thenReturn(passenger); when(crateEvent.getMount()).thenReturn(mount);
            keeper.onNpcMount(crateEvent);
            verify(crateEvent).setCancelled(true);
            EntityMountEvent gerwantEvent = mock(EntityMountEvent.class);
            when(gerwantEvent.getEntity()).thenReturn(passenger); when(gerwantEvent.getMount()).thenReturn(mount);
            gerwant.onNpcMount(gerwantEvent);
            verify(gerwantEvent).setCancelled(true);
        }
    }

    @Test void ordinaryMountsRemainAllowed() {
        Entity passenger = mock(Entity.class), mount = mock(Entity.class); tag(passenger, false); tag(mount, false);
        EntityMountEvent event = mock(EntityMountEvent.class);
        when(event.getEntity()).thenReturn(passenger); when(event.getMount()).thenReturn(mount);
        keeper.onNpcMount(event); gerwant.onNpcMount(event);
        verify(event, never()).setCancelled(anyBoolean());
    }

    private EntityDeathEvent death(EntityType type, GameMode mode) {
        Player player = mock(Player.class); when(player.getUniqueId()).thenReturn(PLAYER); when(player.getGameMode()).thenReturn(mode);
        LivingEntity mob = mock(LivingEntity.class); when(mob.getKiller()).thenReturn(player);
        EntityDeathEvent event = mock(EntityDeathEvent.class); when(event.getEntity()).thenReturn(mob); when(event.getEntityType()).thenReturn(type);
        return event;
    }
    private void tag(Entity entity, boolean tagged) {
        PersistentDataContainer data = mock(PersistentDataContainer.class); when(entity.getPersistentDataContainer()).thenReturn(data);
        when(data.has(any(NamespacedKey.class), eq(PersistentDataType.BYTE))).thenReturn(tagged);
    }
    private void insert(String id) throws SQLException {
        try (PreparedStatement statement = db.prepareStatement("INSERT INTO gerwant_contracts(uuid,day,slot,contract_id,progress,claimed) VALUES(?,?,0,?,0,0)")) {
            statement.setString(1, PLAYER.toString()); statement.setString(2, DAY); statement.setString(3, id); statement.executeUpdate();
        }
    }
    private int progress() throws SQLException {
        try (Statement statement = db.createStatement(); ResultSet result = statement.executeQuery("SELECT progress FROM gerwant_contracts")) {
            assertTrue(result.next()); return result.getInt(1);
        }
    }
}
