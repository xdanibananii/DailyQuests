package pl.dailyquests;

import io.papermc.paper.event.block.DragonEggFormEvent;
import io.papermc.paper.registry.RegistryAccess;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.boss.BossBar;
import org.bukkit.boss.DragonBattle;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.EnderDragonPart;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Queue;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real SQL transactions and real cancellable events, with explicit Paper tick and entity state. */
class DragonBossSystemTest {
    private static final UUID WORLD = UUID.fromString("51515151-2222-3333-4444-555555555555");
    private static final UUID DRAGON = UUID.fromString("52525252-2222-3333-4444-555555555555");
    private static final UUID FIRST = UUID.fromString("53535353-2222-3333-4444-555555555555");
    private static final UUID SECOND = UUID.fromString("54545454-2222-3333-4444-555555555555");
    private static final Instant NOW = Instant.parse("2026-12-13T21:15:30.123456789Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final Logger LOGGER = Logger.getLogger(DragonBossSystemTest.class.getName());

    @TempDir Path temp;
    private Connection db;
    private DragonFightStore fights;
    private DragonBossSystem boss;
    private DragonEggSystem eggs;
    private DragonDamageAttribution attribution;
    private DailyQuestsPlugin plugin;
    private Server server;
    private World world;
    private YamlConfiguration config;
    private MockedStatic<RegistryAccess> registry;
    private BukkitTask pulse;
    private int currentTick;
    private final List<Runnable> scheduled = new ArrayList<>();
    private final List<EnderDragon> loadedDragons = new ArrayList<>();
    private final Map<UUID, Entity> loadedEntities = new HashMap<>();
    private final Map<Item, TestItem> items = new IdentityHashMap<>();
    private final List<TestItem> drops = new ArrayList<>();
    private final Queue<Boolean> cancelledDrops = new ArrayDeque<>();

    @BeforeEach void setUp() throws Exception {
        registry = PaperRegistryFixture.open();
        db = DriverManager.getConnection("jdbc:sqlite:" + temp.resolve("dailyquests.db"));
        DragonFightStore.initialize(db);
        fights = new DragonFightStore(db, LOGGER);
        config = new YamlConfiguration();
        plugin = mock(DailyQuestsPlugin.class);
        server = mock(Server.class);
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        pulse = mock(BukkitTask.class);
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.getLogger()).thenReturn(LOGGER);
        when(plugin.getServer()).thenReturn(server);
        when(server.getScheduler()).thenReturn(scheduler);
        when(server.getCurrentTick()).thenAnswer(call -> currentTick);
        when(scheduler.runTask(eq(plugin), any(Runnable.class))).thenAnswer(call -> {
            scheduled.add(call.getArgument(1));
            return mock(BukkitTask.class);
        });
        when(scheduler.runTaskTimer(eq(plugin), any(Runnable.class), anyLong(), anyLong())).thenReturn(pulse);

        world = mock(World.class);
        when(world.getUID()).thenReturn(WORLD);
        when(world.getName()).thenReturn("world_the_end");
        when(world.getEnvironment()).thenReturn(World.Environment.THE_END);
        when(world.getMaxHeight()).thenReturn(256);
        when(world.getHighestBlockYAt(anyInt(), anyInt())).thenReturn(64);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(world.getEntitiesByClass(EnderDragon.class)).thenAnswer(call -> List.copyOf(loadedDragons));
        when(world.getEntitiesByClass(Item.class)).thenAnswer(call -> List.copyOf(items.keySet()));
        when(server.getWorlds()).thenReturn(List.of(world));
        when(server.getWorld(WORLD)).thenReturn(world);
        when(server.getEntity(any(UUID.class))).thenAnswer(call -> loadedEntities.get(call.getArgument(0)));

        eggs = mock(DragonEggSystem.class);
        attribution = mock(DragonDamageAttribution.class);
        when(attribution.attacker(any(EntityDamageEvent.class)))
                .thenReturn(new DragonDamageAttribution.Attacker(FIRST, "Alicja"));
        when(eggs.createEgg(any(DragonFightStore.KillRecord.class))).thenAnswer(call -> {
            ItemStack stack = mock(ItemStack.class);
            when(stack.getAmount()).thenReturn(1);
            return stack;
        });
        when(eggs.eggNumber(any(Item.class))).thenAnswer(call -> {
            TestItem item = items.get(call.getArgument(0));
            return item == null || item.number <= 0 ? OptionalLong.empty() : OptionalLong.of(item.number);
        });
        doAnswer(call -> {
            TestItem item = items.get(call.getArgument(0));
            DragonFightStore.KillRecord kill = call.getArgument(1);
            item.number = kill.eggNumber();
            item.taggedBeforeSpawn = !item.valid;
            return null;
        }).when(eggs).tagItemEntity(any(Item.class), any(DragonFightStore.KillRecord.class));
        when(world.dropItem(any(Location.class), any(ItemStack.class), any())).thenAnswer(call -> {
            TestItem item = new TestItem(call.getArgument(1));
            item.location = ((Location) call.getArgument(0)).clone();
            Consumer<Item> beforeSpawn = call.getArgument(2);
            beforeSpawn.accept(item.entity);
            boolean cancelled = !cancelledDrops.isEmpty() && cancelledDrops.remove();
            item.valid = !cancelled;
            item.dead = cancelled;
            drops.add(item);
            return item.entity;
        });
        boss = new DragonBossSystem(plugin, fights, eggs, attribution, CLOCK);
    }

    @AfterEach void tearDown() throws Exception {
        try {
            if (boss != null) boss.close();
        } finally {
            try { if (db != null) db.close(); }
            finally { if (registry != null) registry.close(); }
        }
    }

    @Test void freshRespawnReceivesLevelTwoAndFull250HealthAfterTheFirstKill() throws Exception {
        TestDragon first = dragon(DRAGON, 200);
        boss.start();
        assertEquals(1, fights.activeFight(DRAGON).orElseThrow().level());
        assertEquals(200, first.maximum);
        finish(first);
        first.removeFromWorld();

        TestDragon second = dragon(UUID.randomUUID(), 200);
        boss.onSpawn(new CreatureSpawnEvent(second.entity, CreatureSpawnEvent.SpawnReason.DEFAULT));
        assertTrue(fights.activeFight(second.id).isEmpty(), "The battle UUID is available after the spawn event");
        runScheduledTick();

        DragonFightStore.Fight fight = fights.activeFight(second.id).orElseThrow();
        assertEquals(2, fight.level());
        assertEquals(250, fight.maxHealth());
        assertEquals(250, second.maximum);
        assertEquals(250, second.health);
        verify(second.bar).setTitle("Smok Endu [Poziom 2]");
        assertEquals(1, fights.completedKills(WORLD));
    }

    @Test void reloadAndDatabaseRestartPreservePartialHealthAndTheSavedMaximum() throws Exception {
        TestDragon dragon = dragon(DRAGON, 200);
        boss.start();
        dragon.health = 73.5;
        config.set("end-dragon.base-health", 600);
        assertTrue(boss.reloadSettings());
        boss.tick();
        assertEquals(73.5, dragon.health);
        assertEquals(200, dragon.maximum);

        clearInvocations(dragon.entity);
        restart();

        assertEquals(73.5, dragon.health);
        assertEquals(200, dragon.maximum);
        assertEquals(200, fights.activeFight(DRAGON).orElseThrow().maxHealth());
        verify(dragon.entity, never()).setHealth(anyDouble());
    }

    @Test void alreadyDyingDragonAtOneHealthIsNeverHealedOnStartOrTick() throws Exception {
        fights.begin(WORLD, "world_the_end", DRAGON, level -> 200, NOW);
        TestDragon dragon = dragon(DRAGON, 1);
        dragon.phase = EnderDragon.Phase.DYING;

        boss.start();
        boss.tick();
        restart();
        boss.tick();

        assertEquals(1, dragon.health);
        verify(dragon.entity, never()).setHealth(anyDouble());
        assertTrue(fights.activeFight(DRAGON).isPresent());
        assertEquals(0, fights.completedKills(WORLD));
    }

    @Test void acceptedParentHitIsCappedToHealthBeforeTheHitEvenWhenTheDragonIsNowDead() throws Exception {
        TestDragon dragon = dragon(DRAGON, 40);
        boss.start();
        EntityDamageEvent hit = hit(dragon.entity, 150);
        boss.onDamage(hit);
        dragon.health = 0;
        runScheduledTick();

        DragonFightStore.KillRecord kill = finish(dragon);
        assertEquals(40, kill.totalDamage());
        assertEquals(40, kill.participants().getFirst().damage());
        assertEquals(100, kill.participants().getFirst().percent());
    }

    @Test void parentDamageUsesTheFinalDamageAfterModifiersRatherThanTheBaseDamage() throws Exception {
        TestDragon dragon = dragon(DRAGON, 200);
        boss.start();
        var modifiers = new EnumMap<EntityDamageEvent.DamageModifier, Double>(EntityDamageEvent.DamageModifier.class);
        modifiers.put(EntityDamageEvent.DamageModifier.BASE, 120.0);
        modifiers.put(EntityDamageEvent.DamageModifier.ARMOR, -100.0);
        var functions = new EnumMap<EntityDamageEvent.DamageModifier,
                com.google.common.base.Function<? super Double, Double>>(EntityDamageEvent.DamageModifier.class);
        functions.put(EntityDamageEvent.DamageModifier.BASE, ignored -> 0.0);
        functions.put(EntityDamageEvent.DamageModifier.ARMOR, ignored -> -100.0);
        EntityDamageEvent hit = new EntityDamageEvent(dragon.entity, EntityDamageEvent.DamageCause.CUSTOM,
                mock(DamageSource.class), modifiers, functions);
        assertEquals(120, hit.getDamage());
        assertEquals(20, hit.getFinalDamage());
        boss.onDamage(hit);

        DragonFightStore.KillRecord kill = finish(dragon);
        assertEquals(20, kill.totalDamage());
    }

    @Test void regenerationAllowsTotalDamageAboveMaximumAndPercentagesUseAssignedDamage() throws Exception {
        TestDragon dragon = dragon(DRAGON, 200);
        boss.start();
        boss.onDamage(hit(dragon.entity, 150));
        dragon.health = 50;
        boss.tick();
        dragon.health = 200;
        EntityDamageEvent second = hit(dragon.entity, 125);
        when(attribution.attacker(second)).thenReturn(new DragonDamageAttribution.Attacker(SECOND, "Bartek"));
        boss.onDamage(second);
        dragon.health = 75;
        boss.tick();

        DragonFightStore.KillRecord kill = finish(dragon);
        assertEquals(200, kill.maxHealth());
        assertEquals(275, kill.totalDamage());
        assertEquals(List.of(FIRST, SECOND), kill.participants().stream().map(DragonFightStore.Participant::playerId).toList());
        assertEquals(150, kill.participants().get(0).damage());
        assertEquals(125, kill.participants().get(1).damage());
        assertEquals(150.0 / 275 * 100, kill.participants().get(0).percent(), 1e-10);
        assertEquals(100, kill.participants().stream().mapToDouble(DragonFightStore.Participant::percent).sum(), 1e-10);
    }

    @Test void cancelledZeroAndPartEventsNeverRecordDamage() throws Exception {
        TestDragon dragon = dragon(DRAGON, 200);
        boss.start();
        EntityDamageEvent cancelled = hit(dragon.entity, 90);
        cancelled.setCancelled(true);
        boss.onDamage(cancelled);
        boss.onDamage(hit(dragon.entity, 0));
        EnderDragonPart part = mock(EnderDragonPart.class);
        when(part.getParent()).thenReturn(dragon.entity);
        boss.onDamage(hit(part, 100));
        boss.tick();

        DragonFightStore.KillRecord kill = finish(dragon);
        assertEquals(0, kill.totalDamage());
        assertTrue(kill.participants().isEmpty());
        verifyNoInteractions(attribution);
    }

    @Test void damageCancelledAfterOurMonitorListenerDoesNotEnterHistory() throws Exception {
        TestDragon dragon = dragon(DRAGON, 200);
        boss.start();
        EntityDamageEvent hit = hit(dragon.entity, 60);
        boss.onDamage(hit);
        hit.setCancelled(true);

        DragonFightStore.KillRecord kill = finish(dragon);
        assertEquals(0, kill.totalDamage());
        assertTrue(kill.participants().isEmpty());
    }

    @Test void lateDamageChangesUseFinalEventValueAndEachHitsOriginalHealth() throws Exception {
        TestDragon dragon = dragon(DRAGON, 60);
        boss.start();
        EntityDamageEvent reduced = hit(dragon.entity, 90);
        boss.onDamage(reduced);
        reduced.setDamage(15);
        dragon.health = 45;
        boss.tick();
        EntityDamageEvent increased = hit(dragon.entity, 10);
        boss.onDamage(increased);
        increased.setDamage(100);
        dragon.health = 1;
        boss.tick();

        DragonFightStore.KillRecord kill = finish(dragon);
        assertEquals(60, kill.totalDamage(), "15 final damage plus the second hit capped at its 45 HP snapshot");
    }

    @Test void failedDamageWriteIsRetriedBeforeDeathAndNeverCountsTheHitTwice() throws Exception {
        TestDragon dragon = dragon(DRAGON, 200);
        boss.start();
        sql("CREATE TRIGGER reject_damage BEFORE INSERT ON dq_dragon_damage BEGIN SELECT RAISE(FAIL,'damage unavailable'); END");
        boss.onDamage(hit(dragon.entity, 30));
        boss.onDeath(death(dragon));
        runScheduledTick();
        boss.tick();
        assertTrue(fights.findKillByDragonId(DRAGON).isEmpty());
        assertEquals(0, fights.completedKills(WORLD));

        sql("DROP TRIGGER reject_damage");
        boss.tick();
        boss.tick();

        DragonFightStore.KillRecord kill = fights.findKillByDragonId(DRAGON).orElseThrow();
        assertEquals(30, kill.totalDamage());
        assertEquals(1, fights.completedKills(WORLD));
        assertEquals(1, fights.pendingEggs().size());
    }

    @Test void anAlreadyCancelledDeathAndALateCancellationBothLeaveTheFightOpen() throws Exception {
        TestDragon dragon = dragon(DRAGON, 200);
        boss.start();
        EntityDeathEvent alreadyCancelled = death(dragon);
        alreadyCancelled.setCancelled(true);
        boss.onDeath(alreadyCancelled);
        EntityDeathEvent lateCancelled = death(dragon);
        boss.onDeath(lateCancelled);
        lateCancelled.setCancelled(true);
        runScheduledTick();
        boss.tick();

        assertTrue(fights.activeFight(DRAGON).isPresent());
        assertEquals(0, fights.completedKills(WORLD));
        assertTrue(fights.pendingEggs().isEmpty());
        assertTrue(drops.isEmpty());
        finish(dragon);
        assertEquals(1, fights.completedKills(WORLD));
    }

    @Test void duplicateDeathIncludingAfterRestartNeverAwardsASecondEggOrLevel() throws Exception {
        TestDragon dragon = dragon(DRAGON, 200);
        boss.start();
        EntityDeathEvent death = death(dragon);
        boss.onDeath(death);
        boss.onDeath(death);
        boss.onDeath(death(dragon));
        runScheduledTick();
        dragon.removeFromWorld();
        boss.tick();
        DragonFightStore.KillRecord original = fights.findKillByDragonId(DRAGON).orElseThrow();
        assertEquals(1, drops.size());
        assertTrue(fights.pendingEggs().isEmpty());

        restart();
        boss.onDeath(death(dragon));
        runScheduledTick();
        boss.tick();

        assertEquals(original, fights.findKillByDragonId(DRAGON).orElseThrow());
        assertEquals(1, fights.completedKills(WORLD));
        assertEquals(1, drops.size());
        assertTrue(fights.pendingEggs().isEmpty());
    }

    @Test void aSingleLookupFailureDoesNotLoseAnAcceptedDeathAndTheNextTickFinishesOnce() throws Exception {
        fights = spy(fights);
        boss = new DragonBossSystem(plugin, fights, eggs, attribution, CLOCK);
        TestDragon dragon = dragon(DRAGON, 200);
        boss.start();
        doThrow(new SQLException("one unavailable lookup")).doCallRealMethod().when(fights).activeFight(DRAGON);

        boss.onDeath(death(dragon));
        runScheduledTick();
        assertEquals(0, fights.completedKills(WORLD));
        assertTrue(fights.findKillByDragonId(DRAGON).isEmpty());
        boss.tick();
        boss.tick();

        assertEquals(1, fights.completedKills(WORLD));
        assertEquals(1, fights.pendingEggs().size());
        assertEquals(NOW, fights.findKillByDragonId(DRAGON).orElseThrow().killedAt());
    }

    @Test void pendingEggWaitsForTheDeathAnimationAndLoadedChunkThenDropsExactlyOnce() throws Exception {
        TestDragon dragon = dragon(DRAGON, 200);
        boss.start();
        DragonFightStore.KillRecord kill = finish(dragon);
        boss.tick();
        boss.tick();
        assertTrue(drops.isEmpty());
        assertEquals(List.of(kill), fights.pendingEggs());
        assertEquals(1, dragon.health);

        dragon.removeFromWorld();
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(false);
        boss.tick();
        assertTrue(drops.isEmpty());
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        boss.tick();
        boss.tick();

        assertEquals(1, drops.size());
        TestItem egg = drops.getFirst();
        assertEquals(kill.eggNumber(), egg.number);
        assertTrue(egg.taggedBeforeSpawn);
        assertTrue(egg.valid);
        assertEquals(4.5, egg.location.getX());
        assertEquals(65.25, egg.location.getY());
        assertEquals(0.5, egg.location.getZ());
        assertTrue(fights.pendingEggs().isEmpty());
    }

    @Test void aCancelledDropKeepsTheOriginalEggPendingAndRetriesWithoutDuplication() throws Exception {
        TestDragon dragon = dragon(DRAGON, 200);
        boss.start();
        DragonFightStore.KillRecord kill = finish(dragon);
        dragon.removeFromWorld();
        cancelledDrops.add(true);

        boss.tick();
        assertEquals(List.of(kill), fights.pendingEggs());
        assertEquals(1, drops.size());
        assertFalse(drops.getFirst().valid);
        assertEquals(0, validNumberedItems(kill.eggNumber()));
        boss.tick();
        boss.tick();

        assertTrue(fights.pendingEggs().isEmpty());
        assertEquals(2, drops.size());
        assertEquals(kill.eggNumber(), drops.getFirst().number);
        assertEquals(kill.eggNumber(), drops.getLast().number);
        assertEquals(1, validNumberedItems(kill.eggNumber()));
        assertEquals(1, fights.completedKills(WORLD));
    }

    @Test void failedAcknowledgementRemovesOnlyTheNewItemAndRetriesTheSameEgg() throws Exception {
        TestDragon dragon = dragon(DRAGON, 200);
        boss.start();
        DragonFightStore.KillRecord kill = finish(dragon);
        dragon.removeFromWorld();
        TestItem unrelated = existingItem(9999);
        rejectAcknowledgements();

        boss.tick();
        assertEquals(List.of(kill), fights.pendingEggs());
        assertEquals(1, drops.size());
        assertFalse(drops.getFirst().valid);
        verify(drops.getFirst().entity).remove();
        assertTrue(unrelated.valid);
        verify(unrelated.entity, never()).remove();

        sql("DROP TRIGGER reject_delivery");
        boss.tick();
        boss.tick();
        assertEquals(2, drops.size());
        assertEquals(kill.eggNumber(), drops.getLast().number);
        assertEquals(1, validNumberedItems(kill.eggNumber()));
        assertTrue(fights.pendingEggs().isEmpty());
        assertTrue(unrelated.valid);
    }

    @Test void anExistingNumberedItemIsAdoptedWithoutSpawningOrRemovingItOnAcknowledgementFailure() throws Exception {
        TestDragon dragon = dragon(DRAGON, 200);
        boss.start();
        DragonFightStore.KillRecord kill = finish(dragon);
        dragon.removeFromWorld();
        TestItem savedItem = existingItem(kill.eggNumber());
        restart();
        rejectAcknowledgements();

        boss.tick();
        assertEquals(List.of(kill), fights.pendingEggs());
        assertTrue(savedItem.valid);
        assertTrue(drops.isEmpty());
        verify(savedItem.entity, never()).remove();

        sql("DROP TRIGGER reject_delivery");
        boss.tick();
        boss.tick();
        assertTrue(fights.pendingEggs().isEmpty());
        assertEquals(1, validNumberedItems(kill.eggNumber()));
        assertTrue(drops.isEmpty());
    }

    @Test void vanillaEggSuppressionOnlyTargetsAManagedBattleInTheEnd() throws Exception {
        TestDragon managed = dragon(DRAGON, 200);
        boss.start();
        DragonEggFormEvent managedEgg = eggEvent(world, managed.battle);
        boss.onVanillaEgg(managedEgg);
        assertTrue(managedEgg.isCancelled());

        TestDragon unrelated = dragon(UUID.randomUUID(), 200);
        DragonEggFormEvent unrelatedEgg = eggEvent(world, unrelated.battle);
        boss.onVanillaEgg(unrelatedEgg);
        assertFalse(unrelatedEgg.isCancelled());
        assertTrue(fights.activeFight(unrelated.id).isEmpty());

        World overworld = mock(World.class);
        when(overworld.getEnvironment()).thenReturn(World.Environment.NORMAL);
        DragonEggFormEvent elsewhere = eggEvent(overworld, managed.battle);
        boss.onVanillaEgg(elsewhere);
        assertFalse(elsewhere.isCancelled());
        DragonBattle emptyBattle = mock(DragonBattle.class);
        DragonEggFormEvent noDragon = eggEvent(world, emptyBattle);
        boss.onVanillaEgg(noDragon);
        assertFalse(noDragon.isCancelled());
    }

    @Test void dragonlessVanillaEggNeedsAnAcceptedDeathInTheSameWorldAndSameTick() throws Exception {
        TestDragon dragon = dragon(DRAGON, 200);
        boss.start();
        EntityDeathEvent death = death(dragon);
        boss.onDeath(death);
        DragonBattle noDragon = mock(DragonBattle.class);
        DragonEggFormEvent sameTick = eggEvent(world, noDragon);
        boss.onVanillaEgg(sameTick);
        assertTrue(sameTick.isCancelled());

        World anotherEnd = mock(World.class);
        when(anotherEnd.getEnvironment()).thenReturn(World.Environment.THE_END);
        when(anotherEnd.getUID()).thenReturn(UUID.randomUUID());
        DragonEggFormEvent otherWorld = eggEvent(anotherEnd, noDragon);
        boss.onVanillaEgg(otherWorld);
        assertFalse(otherWorld.isCancelled());

        death.setCancelled(true);
        DragonEggFormEvent cancelledDeath = eggEvent(world, noDragon);
        boss.onVanillaEgg(cancelledDeath);
        assertFalse(cancelledDeath.isCancelled());
        runScheduledTick();
        finish(dragon);
        DragonEggFormEvent later = eggEvent(world, noDragon);
        boss.onVanillaEgg(later);
        assertFalse(later.isCancelled(), "An old world kill must not cancel an unrelated egg event");
    }

    @Test void spawnCancelledAfterTheMonitorListenerNeverBeginsTheFight() throws Exception {
        TestDragon dragon = dragon(DRAGON, 200);
        CreatureSpawnEvent spawn = new CreatureSpawnEvent(dragon.entity, CreatureSpawnEvent.SpawnReason.DEFAULT);
        boss.onSpawn(spawn);
        spawn.setCancelled(true);
        runScheduledTick();

        assertTrue(fights.activeFight(DRAGON).isEmpty());
        verify(dragon.attribute, never()).setBaseValue(anyDouble());
        verify(dragon.entity, never()).setHealth(anyDouble());
    }

    @Test void disablingNewFightsStillAllowsASavedFightToFinish() throws Exception {
        fights.begin(WORLD, "world_the_end", DRAGON, level -> 200, NOW);
        TestDragon saved = dragon(DRAGON, 80);
        config.set("end-dragon.enabled", false);
        assertTrue(boss.reloadSettings());
        boss.start();
        TestDragon fresh = dragon(UUID.randomUUID(), 200);
        boss.onSpawn(new CreatureSpawnEvent(fresh.entity, CreatureSpawnEvent.SpawnReason.DEFAULT));
        runScheduledTick();
        assertTrue(fights.activeFight(fresh.id).isEmpty());
        boss.onDamage(hit(saved.entity, 25));

        DragonFightStore.KillRecord kill = finish(saved);
        assertEquals(25, kill.totalDamage());
        assertEquals(1, fights.completedKills(WORLD));
        assertEquals(200, kill.maxHealth());
        boss.onDeath(death(fresh));
        runScheduledTick();
        assertEquals(1, fights.completedKills(WORLD));
        assertTrue(fights.findKillByDragonId(fresh.id).isEmpty());
    }

    @Test void closeConfirmsPendingDamageAndDeathBeforeCancellingThePulse() throws Exception {
        TestDragon dragon = dragon(DRAGON, 200);
        boss.start();
        boss.onDamage(hit(dragon.entity, 35));
        boss.onDeath(death(dragon));
        boss.close();

        DragonFightStore.KillRecord kill = fights.findKillByDragonId(DRAGON).orElseThrow();
        assertEquals(35, kill.totalDamage());
        assertEquals(1, fights.completedKills(WORLD));
        assertEquals(List.of(kill), fights.pendingEggs());
        verify(pulse).cancel();
        verify(eggs).close();
    }

    @Test void summaryUsesTheSameRankedContributionsAsHistoryAndTheNumberedEgg() throws Exception {
        TestDragon dragon = dragon(DRAGON, 200);
        boss.start();
        boss.onDamage(hit(dragon.entity, 60));
        EntityDamageEvent second = hit(dragon.entity, 20);
        when(attribution.attacker(second)).thenReturn(new DragonDamageAttribution.Attacker(SECOND, "Bartek"));
        boss.onDamage(second);
        DragonFightStore.KillRecord kill = finish(dragon);

        List<String> summary = DragonBossSystem.summary(kill).stream()
                .map(PlainTextComponentSerializer.plainText()::serialize).toList();
        assertTrue(summary.contains("1. Alicja: 60,0 DMG (75,0%)"));
        assertTrue(summary.contains("2. Bartek: 20,0 DMG (25,0%)"));
        assertTrue(summary.getFirst().contains("Poziom 1"));
        assertTrue(summary.getLast().endsWith("#" + kill.eggNumber()));
        verify(server, times(summary.size())).broadcast(any(Component.class));
    }

    private TestDragon dragon(UUID id, double health) { return new TestDragon(id, health); }

    private EntityDamageEvent hit(Entity entity, double damage) {
        return new EntityDamageEvent(entity, EntityDamageEvent.DamageCause.CUSTOM, mock(DamageSource.class), damage);
    }

    private EntityDeathEvent death(TestDragon dragon) {
        return new EntityDeathEvent(dragon.entity, mock(DamageSource.class), new ArrayList<>());
    }

    private DragonFightStore.KillRecord finish(TestDragon dragon) throws SQLException {
        boss.onDeath(death(dragon));
        dragon.phase = EnderDragon.Phase.DYING;
        dragon.health = 1;
        runScheduledTick();
        return fights.findKillByDragonId(dragon.id).orElseThrow();
    }

    private void runScheduledTick() {
        currentTick++;
        List<Runnable> ready = List.copyOf(scheduled);
        scheduled.clear();
        ready.forEach(Runnable::run);
    }

    private void restart() throws SQLException {
        boss.close();
        scheduled.clear();
        db.close();
        db = DriverManager.getConnection("jdbc:sqlite:" + temp.resolve("dailyquests.db"));
        fights = new DragonFightStore(db, LOGGER);
        boss = new DragonBossSystem(plugin, fights, eggs, attribution, CLOCK);
        boss.start();
    }

    private void sql(String statement) throws SQLException {
        try (Statement query = db.createStatement()) { query.execute(statement); }
    }

    private void rejectAcknowledgements() throws SQLException {
        sql("CREATE TRIGGER reject_delivery BEFORE UPDATE OF egg_delivered ON dq_dragon_kills "
                + "WHEN NEW.egg_delivered=1 BEGIN SELECT RAISE(FAIL,'delivery unavailable'); END");
    }

    private DragonEggFormEvent eggEvent(World eventWorld, DragonBattle battle) {
        Block block = mock(Block.class);
        BlockState state = mock(BlockState.class);
        when(block.getWorld()).thenReturn(eventWorld);
        return new DragonEggFormEvent(block, state, battle);
    }

    private TestItem existingItem(long number) {
        ItemStack stack = mock(ItemStack.class);
        when(stack.getAmount()).thenReturn(1);
        TestItem item = new TestItem(stack);
        item.valid = true;
        item.number = number;
        return item;
    }

    private long validNumberedItems(long number) {
        return items.values().stream().filter(item -> item.valid && !item.dead && item.number == number).count();
    }

    private final class TestDragon {
        final UUID id;
        final EnderDragon entity = mock(EnderDragon.class);
        final AttributeInstance attribute = mock(AttributeInstance.class);
        final DragonBattle battle = mock(DragonBattle.class);
        final BossBar bar = mock(BossBar.class);
        double health;
        double maximum = 200;
        boolean valid = true;
        boolean dead;
        EnderDragon.Phase phase = EnderDragon.Phase.CIRCLING;

        TestDragon(UUID id, double health) {
            this.id = id;
            this.health = health;
            when(entity.getUniqueId()).thenReturn(id);
            when(entity.getWorld()).thenReturn(world);
            when(entity.getHealth()).thenAnswer(call -> this.health);
            when(entity.isValid()).thenAnswer(call -> valid);
            when(entity.isDead()).thenAnswer(call -> dead);
            when(entity.getPhase()).thenAnswer(call -> phase);
            when(entity.getLocation()).thenAnswer(call -> new Location(world, 0.5, 80, 0.5));
            when(entity.getAttribute(Attribute.MAX_HEALTH)).thenReturn(attribute);
            when(attribute.getValue()).thenAnswer(call -> maximum);
            when(attribute.getBaseValue()).thenAnswer(call -> maximum);
            doAnswer(call -> { maximum = call.getArgument(0); return null; }).when(attribute).setBaseValue(anyDouble());
            doAnswer(call -> {
                double requested = call.getArgument(0);
                assertTrue(Double.isFinite(requested) && requested >= 0 && requested <= maximum,
                        "Paper only accepts health inside the effective attribute range");
                this.health = requested;
                return null;
            }).when(entity).setHealth(anyDouble());
            when(entity.getDragonBattle()).thenReturn(battle);
            when(entity.getBossBar()).thenReturn(bar);
            when(battle.getEnderDragon()).thenReturn(entity);
            when(battle.getEndPortalLocation()).thenReturn(new Location(world, 0, 64, 0));
            loadedDragons.add(entity);
            loadedEntities.put(id, entity);
        }

        void removeFromWorld() {
            valid = false;
            dead = true;
            loadedDragons.remove(entity);
            loadedEntities.remove(id);
        }
    }

    private final class TestItem {
        final Item entity = mock(Item.class);
        boolean valid;
        boolean dead;
        boolean taggedBeforeSpawn;
        long number;
        Location location;

        TestItem(ItemStack stack) {
            items.put(entity, this);
            when(entity.getItemStack()).thenReturn(stack);
            when(entity.isValid()).thenAnswer(call -> valid);
            when(entity.isDead()).thenAnswer(call -> dead);
            doAnswer(call -> { valid = false; dead = true; return null; }).when(entity).remove();
        }
    }
}
