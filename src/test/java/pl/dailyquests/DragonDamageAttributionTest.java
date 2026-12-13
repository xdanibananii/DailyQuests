package pl.dailyquests;

import io.papermc.paper.registry.RegistryAccess;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.RespawnAnchor;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Skeleton;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Trident;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DragonDamageAttributionTest {
    private DailyQuestsPlugin plugin;
    private DragonDamageAttribution attribution;
    private World end;
    private EnderDragon dragon;
    private MockedStatic<RegistryAccess> registry;
    private final AtomicInteger tick = new AtomicInteger(100);

    @BeforeEach void setUp() {
        registry = PaperRegistryFixture.open();
        plugin = mock(DailyQuestsPlugin.class);
        when(plugin.namespace()).thenReturn("dailyquests");
        attribution = new DragonDamageAttribution(plugin, tick::get);
        end = mock(World.class);
        when(end.getUID()).thenReturn(UUID.randomUUID());
        when(end.getEnvironment()).thenReturn(World.Environment.THE_END);
        dragon = mock(EnderDragon.class);
        when(dragon.getWorld()).thenReturn(end);
    }

    @AfterEach void tearDown() {
        if (registry != null) registry.close();
    }

    @Test void directAndSourcePlayersAreRecognizedWithoutGameModeRestrictions() {
        Player attacker = player("Archer");
        EntityDamageEvent sourceHit = damage(attacker, null);
        assertEquals(expected(attacker), attribution.attacker(sourceHit));
        EntityDamageByEntityEvent melee = mock(EntityDamageByEntityEvent.class);
        when(melee.getDamager()).thenReturn(attacker);
        assertEquals(expected(attacker), attribution.attacker(melee));
        verify(attacker, never()).getGameMode();
        when(sourceHit.isCancelled()).thenReturn(true);
        assertNull(attribution.attacker(sourceHit));
        assertNull(attribution.attacker(damage(mock(Skeleton.class), null)));
    }

    @Test void arrowAndTridentKeepVerifiedPlayerAfterLogoutAndListenerRestart() {
        Player player = player("OfflineArcher");
        for (Class<? extends Projectile> type : List.<Class<? extends Projectile>>of(Arrow.class, Trident.class)) {
            Projectile projectile = projectile(type, player);
            ProjectileLaunchEvent launch = launch(projectile);
            attribution.onProjectileLaunch(launch);
            when(projectile.getShooter()).thenReturn(null);
            DragonDamageAttribution restarted = new DragonDamageAttribution(plugin, tick::get);

            assertEquals(expected(player), restarted.attacker(damage(null, projectile)));
        }
    }

    @Test void unverifiedOwnerUuidCancelledLaunchAndChangedOwnerCannotBorrowPlayerCredit() {
        Player player = player("KnownPlayer");
        Projectile projectile = projectile(Arrow.class, player);
        when(projectile.getShooter()).thenReturn(null);
        assertNull(attribution.attacker(damage(null, projectile)), "A UUID alone is not evidence that the owner was a player");
        when(projectile.getShooter()).thenReturn(player);
        ProjectileLaunchEvent launch = launch(projectile);
        when(launch.isCancelled()).thenReturn(true);
        attribution.onProjectileLaunch(launch);
        when(projectile.getShooter()).thenReturn(null);
        assertNull(attribution.attacker(damage(null, projectile)));

        when(launch.isCancelled()).thenReturn(false);
        when(projectile.getShooter()).thenReturn(player);
        attribution.onProjectileLaunch(launch);
        Skeleton skeleton = mock(Skeleton.class);
        when(projectile.getShooter()).thenReturn(skeleton);
        assertNull(attribution.attacker(damage(null, projectile)));
        when(projectile.getShooter()).thenReturn(null);
        when(projectile.getOwnerUniqueId()).thenReturn(UUID.randomUUID());
        assertNull(attribution.attacker(damage(null, projectile)));
    }

    @Test void tntUsesItsKnownSourceAndNeverAnUnrelatedNearbyPlayer() {
        Player player = player("TntOwner");
        TNTPrimed tnt = mock(TNTPrimed.class);
        when(tnt.getSource()).thenReturn(player);
        assertEquals(expected(player), attribution.attacker(damage(null, tnt)));
        when(tnt.getSource()).thenReturn(null);
        assertNull(attribution.attacker(damage(null, tnt)));
    }

    @Test void malformedMetadataOrExplicitNonPlayerDamageOwnerCannotReuseARecordedPlayer() {
        Player player = player("FirstOwner");
        Projectile projectile = projectile(Arrow.class, player);
        attribution.onProjectileLaunch(launch(projectile));
        Skeleton actualOwner = mock(Skeleton.class);
        assertNull(attribution.attacker(damage(actualOwner, projectile)));
        when(projectile.getShooter()).thenReturn(null);
        projectile.getPersistentDataContainer().set(new NamespacedKey(plugin, "dragon_projectile_player_id"),
                PersistentDataType.STRING, "not-a-uuid");
        assertNull(attribution.attacker(damage(null, projectile)));
    }

    @Test void crystalBacklashRequiresAnActualHitNotVanillasNearestPlayerFallback() {
        Player actual = player("ActualArcher");
        Player nearby = player("Bystander");
        EnderCrystal crystal = mock(EnderCrystal.class);
        when(crystal.getUniqueId()).thenReturn(UUID.randomUUID());
        EntityDamageEvent backlash = damage(nearby, crystal);
        assertNull(attribution.attacker(backlash));
        EntityDamageEvent crystalHit = damage(actual, actual);
        when(crystalHit.getEntity()).thenReturn(crystal);

        attribution.onCrystalDamage(crystalHit);

        assertEquals(expected(actual), attribution.attacker(backlash));
        assertEquals(expected(actual), attribution.attacker(backlash), "Other damaged dragon parts retain the same proven source");
        when(crystalHit.isCancelled()).thenReturn(true);
        assertNull(attribution.attacker(backlash));
        when(crystalHit.isCancelled()).thenReturn(false);
        tick.incrementAndGet();
        assertNull(attribution.attacker(backlash));
    }

    @Test void cancelledCrystalHitDoesNotCreateProof() {
        Player player = player("Cancelled");
        EnderCrystal crystal = mock(EnderCrystal.class);
        when(crystal.getUniqueId()).thenReturn(UUID.randomUUID());
        EntityDamageEvent hit = damage(player, player);
        when(hit.getEntity()).thenReturn(crystal);
        when(hit.isCancelled()).thenReturn(true);

        attribution.onCrystalDamage(hit);

        assertNull(attribution.attacker(damage(player, crystal)));
    }

    @Test void clickedBedFootMatchesOnlyItsHeadSnapshotInTheSameTickAndWorld() {
        Player player = player("BedUser");
        Block foot = bed(10, 64, 10, Bed.Part.FOOT);
        Block head = bed(11, 64, 10, Bed.Part.HEAD);
        when(foot.getRelative(BlockFace.EAST)).thenReturn(head);
        attribution.onInteract(interact(player, foot));
        EntityDamageByBlockEvent explosion = blockDamage(snapshot(head), new Location(end, 11.5, 64.5, 10.5));

        assertEquals(expected(player), attribution.attacker(explosion));
        assertNull(attribution.attacker(blockDamage(snapshot(foot), null)));
        World otherEnd = mock(World.class);
        when(otherEnd.getUID()).thenReturn(UUID.randomUUID());
        assertNull(attribution.attacker(blockDamage(null, new Location(otherEnd, 11.5, 64.5, 10.5))));
        assertNull(attribution.attacker(blockDamage(null, new Location(end, 12.5, 64.5, 10.5))));
        tick.incrementAndGet();
        assertNull(attribution.attacker(explosion));
    }

    @Test void cancelledOrSneakingInteractionsAndLaterCancellationAreNotEvidence() {
        Player player = player("BedUser");
        Block head = bed(11, 64, 10, Bed.Part.HEAD);
        EntityDamageByBlockEvent explosion = blockDamage(snapshot(head), null);
        PlayerInteractEvent interaction = interact(player, head);
        when(interaction.useInteractedBlock()).thenReturn(Event.Result.DENY);
        attribution.onInteract(interaction);
        assertNull(attribution.attacker(explosion));
        when(interaction.useInteractedBlock()).thenReturn(Event.Result.DEFAULT);
        when(player.isSneaking()).thenReturn(true);
        ItemStack held = item(Material.STONE);
        when(player.getInventory().getItemInMainHand()).thenReturn(held);
        attribution.onInteract(interaction);
        assertNull(attribution.attacker(explosion));
        when(player.isSneaking()).thenReturn(false);
        attribution.onInteract(interaction);
        when(interaction.useInteractedBlock()).thenReturn(Event.Result.DENY);
        assertNull(attribution.attacker(explosion));
    }

    @Test void onlyChargedAnchorsWhichWouldExplodeAreRecorded() {
        Player player = player("AnchorUser");
        Block block = anchor(20, 64, 20, 0);
        PlayerInteractEvent interaction = interact(player, block);
        EntityDamageByBlockEvent explosion = blockDamage(snapshot(block), null);
        attribution.onInteract(interaction);
        assertNull(attribution.attacker(explosion));
        RespawnAnchor data = (RespawnAnchor) block.getBlockData();
        when(data.getCharges()).thenReturn(1);
        ItemStack glowstone = item(Material.GLOWSTONE);
        when(interaction.getItem()).thenReturn(glowstone);
        attribution.onInteract(interaction);
        assertNull(attribution.attacker(explosion));
        when(interaction.getItem()).thenReturn(null);
        when(player.getInventory().getItemInOffHand()).thenReturn(glowstone);
        attribution.onInteract(interaction);
        assertNull(attribution.attacker(explosion));
        when(data.getCharges()).thenReturn(4);
        attribution.onInteract(interaction);
        assertEquals(expected(player), attribution.attacker(explosion));
    }

    @Test void sourceLocationWorksWithoutASnapshotButContradictoryOrWrongSourceDoesNot() {
        Player player = player("BedUser");
        Block head = bed(11, 64, 10, Bed.Part.HEAD);
        attribution.onInteract(interact(player, head));
        Location exact = new Location(end, 11.5, 64.5, 10.5);
        assertEquals(expected(player), attribution.attacker(blockDamage(null, exact)));
        assertEquals(expected(player), attribution.attacker(blockDamage(null, new Location(null, 11.5, 64.5, 10.5))));
        assertNull(attribution.attacker(blockDamage(snapshot(head), new Location(end, 30, 70, 30))));
        BlockState wrongSnapshot = snapshot(head);
        BlockData wrongData = mock(BlockData.class);
        when(wrongSnapshot.getBlockData()).thenReturn(wrongData);
        assertNull(attribution.attacker(blockDamage(wrongSnapshot, exact)));
        EntityDamageByBlockEvent unrelated = blockDamage(snapshot(head), exact);
        when(unrelated.getCause()).thenReturn(EntityDamageEvent.DamageCause.CONTACT);
        assertNull(attribution.attacker(unrelated));
        EntityDamageByBlockEvent cancelled = blockDamage(snapshot(head), exact);
        when(cancelled.isCancelled()).thenReturn(true);
        assertNull(attribution.attacker(cancelled));
    }

    @Test void overworldBedUseDoesNotBecomeExplosionEvidence() {
        Player player = player("Sleeper");
        when(end.getEnvironment()).thenReturn(World.Environment.NORMAL);
        Block head = bed(11, 64, 10, Bed.Part.HEAD);
        attribution.onInteract(interact(player, head));
        assertNull(attribution.attacker(blockDamage(snapshot(head), null)));
    }

    private Player player(String name) {
        Player player = mock(Player.class);
        PlayerInventory inventory = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inventory);
        when(player.getName()).thenReturn(name);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        return player;
    }

    private Projectile projectile(Class<? extends Projectile> type, Player owner) {
        Projectile projectile = mock(type);
        PersistentDataContainer data = mock(PersistentDataContainer.class);
        UUID ownerId = owner.getUniqueId();
        Map<NamespacedKey, String> contents = new HashMap<>();
        when(data.get(any(NamespacedKey.class), eq(PersistentDataType.STRING)))
                .thenAnswer(call -> contents.get(call.getArgument(0)));
        doAnswer(call -> { contents.put(call.getArgument(0), call.getArgument(2)); return null; })
                .when(data).set(any(NamespacedKey.class), eq(PersistentDataType.STRING), anyString());
        doAnswer(call -> { contents.remove(call.getArgument(0)); return null; }).when(data).remove(any(NamespacedKey.class));
        when(projectile.getPersistentDataContainer()).thenReturn(data);
        when(projectile.getShooter()).thenReturn(owner);
        when(projectile.getOwnerUniqueId()).thenReturn(ownerId);
        return projectile;
    }

    private static ProjectileLaunchEvent launch(Projectile projectile) {
        ProjectileLaunchEvent event = mock(ProjectileLaunchEvent.class);
        when(event.getEntity()).thenReturn(projectile);
        return event;
    }

    private EntityDamageEvent damage(Entity cause, Entity direct) {
        DamageSource source = mock(DamageSource.class);
        when(source.getCausingEntity()).thenReturn(cause);
        when(source.getDirectEntity()).thenReturn(direct);
        EntityDamageEvent event = mock(EntityDamageEvent.class);
        when(event.getDamageSource()).thenReturn(source);
        when(event.getEntity()).thenReturn(dragon);
        return event;
    }

    private Block bed(int x, int y, int z, Bed.Part part) {
        Bed data = mock(Bed.class);
        when(data.getPart()).thenReturn(part);
        when(data.getFacing()).thenReturn(BlockFace.EAST);
        return block(x, y, z, Material.WHITE_BED, data);
    }

    private Block anchor(int x, int y, int z, int charges) {
        RespawnAnchor data = mock(RespawnAnchor.class);
        when(data.getCharges()).thenReturn(charges);
        when(data.getMaximumCharges()).thenReturn(4);
        return block(x, y, z, Material.RESPAWN_ANCHOR, data);
    }

    private Block block(int x, int y, int z, Material material, BlockData data) {
        Block block = mock(Block.class);
        when(block.getWorld()).thenReturn(end);
        when(block.getX()).thenReturn(x);
        when(block.getY()).thenReturn(y);
        when(block.getZ()).thenReturn(z);
        when(block.getType()).thenReturn(material);
        when(block.getBlockData()).thenReturn(data);
        return block;
    }

    private static BlockState snapshot(Block block) {
        World world = block.getWorld();
        int x = block.getX();
        int y = block.getY();
        int z = block.getZ();
        BlockData data = block.getBlockData();
        BlockState state = mock(BlockState.class);
        when(state.getWorld()).thenReturn(world);
        when(state.getX()).thenReturn(x);
        when(state.getY()).thenReturn(y);
        when(state.getZ()).thenReturn(z);
        when(state.getBlockData()).thenReturn(data);
        return state;
    }

    private static PlayerInteractEvent interact(Player player, Block block) {
        PlayerInteractEvent event = mock(PlayerInteractEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.getClickedBlock()).thenReturn(block);
        when(event.getAction()).thenReturn(Action.RIGHT_CLICK_BLOCK);
        when(event.getHand()).thenReturn(EquipmentSlot.HAND);
        when(event.useInteractedBlock()).thenReturn(Event.Result.DEFAULT);
        return event;
    }

    private EntityDamageByBlockEvent blockDamage(BlockState snapshot, Location location) {
        DamageSource source = mock(DamageSource.class);
        when(source.getDamageLocation()).thenReturn(location);
        EntityDamageByBlockEvent event = mock(EntityDamageByBlockEvent.class);
        when(event.getEntity()).thenReturn(dragon);
        when(event.getDamageSource()).thenReturn(source);
        when(event.getCause()).thenReturn(EntityDamageEvent.DamageCause.BLOCK_EXPLOSION);
        when(event.getDamagerBlockState()).thenReturn(snapshot);
        return event;
    }

    private static ItemStack item(Material material) {
        ItemStack item = mock(ItemStack.class);
        when(item.getType()).thenReturn(material);
        return item;
    }

    private static DragonDamageAttribution.Attacker expected(Player player) {
        return new DragonDamageAttribution.Attacker(player.getUniqueId(), player.getName());
    }
}
