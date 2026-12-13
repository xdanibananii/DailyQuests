package pl.dailyquests;

import io.papermc.paper.event.block.BlockBreakBlockEvent;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDropItemEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DragonEggSystemTest {
    private static final UUID WORLD = UUID.fromString("a6ac76d6-0e22-462f-8bf2-f14696369d96");
    private static final UUID DRAGON = UUID.fromString("eb957ec3-a6d7-466f-8abe-5b18173ff1b6");
    private static final NamespacedKey NUMBER = new NamespacedKey("dailyquests", "dragon_egg_number");
    private static final NamespacedKey DRAGON_ID = new NamespacedKey("dailyquests", "dragon_egg_dragon");
    private static final Logger LOGGER = Logger.getLogger(DragonEggSystemTest.class.getName());

    @TempDir Path temp;
    private DailyQuestsPlugin plugin;
    private DragonFightStore fights;
    private DragonEggSystem eggs;
    private World world;
    private MockedStatic<ItemStack> itemCodec;
    private final List<Runnable> scheduled = new ArrayList<>();
    private final Map<String, Chunk> chunks = new HashMap<>();
    private final Map<Integer, FrozenItem> serialized = new HashMap<>();
    private final Map<ItemStack, TestItem> items = new HashMap<>();
    private DragonFightStore.KillRecord kill;

    @BeforeEach void setUp() throws Exception {
        plugin = mock(DailyQuestsPlugin.class);
        when(plugin.namespace()).thenReturn("dailyquests");
        when(plugin.questZone()).thenReturn(ZoneId.of("Europe/Warsaw"));
        when(plugin.getLogger()).thenReturn(LOGGER);
        Server server = mock(Server.class);
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getScheduler()).thenReturn(scheduler);
        when(scheduler.runTask(eq(plugin), any(Runnable.class))).thenAnswer(call -> {
            scheduled.add(call.getArgument(1));
            return mock(BukkitTask.class);
        });
        world = mock(World.class);
        when(world.getUID()).thenReturn(WORLD);
        fights = mock(DragonFightStore.class);
        kill = record(73, List.of(
                new DragonFightStore.Participant(UUID.randomUUID(), "Alicja", 157.5, 75),
                new DragonFightStore.Participant(UUID.randomUUID(), "Bartek", 52.5, 25)));
        when(fights.findKillByEggNumber(anyLong())).thenReturn(Optional.empty());
        when(fights.findKillByEggNumber(kill.eggNumber())).thenReturn(Optional.of(kill));
        eggs = new DragonEggSystem(plugin, fights);
        // The codec models Paper's persisted item bytes. World/chunk/entity PDC, event order and
        // canonical metadata are exercised; a running Minecraft serializer is not emulated.
        itemCodec = mockStatic(ItemStack.class);
        itemCodec.when(() -> ItemStack.of(Material.DRAGON_EGG, 1))
                .thenAnswer(call -> newItem(Material.DRAGON_EGG).stack);
        itemCodec.when(() -> ItemStack.deserializeBytes(any(byte[].class))).thenAnswer(call -> {
            byte[] bytes = call.getArgument(0);
            FrozenItem frozen = serialized.get(ByteBuffer.wrap(bytes).getInt());
            if (frozen == null) throw new IllegalArgumentException("Unknown test item payload");
            TestItem restored = newItem(frozen.material());
            restored.name = frozen.name();
            restored.lore = frozen.lore();
            restored.values.putAll(frozen.values());
            return restored.stack;
        });
    }

    @AfterEach void tearDown() {
        eggs.close();
        itemCodec.close();
    }

    @Test void numberedItemIncludesAllParticipantsAndTheConfiguredPolishDate() throws Exception {
        ItemStack egg = eggs.createEgg(kill);
        assertTrophy(egg);
        List<String> lore = egg.getItemMeta().getLore();
        assertTrue(lore.stream().anyMatch(line -> line.contains("14 grudnia 2026, 00:30")));
        assertTrue(lore.contains("§fAlicja§7: §f157,5 obrażeń §7(75,0%)"));
        assertTrue(lore.contains("§fBartek§7: §f52,5 obrażeń §7(25,0%)"));
        assertEquals(73, eggs.eggNumber(egg).orElseThrow());
        Item entity = itemEntity(egg);
        eggs.tagItemEntity(entity, kill);
        assertEquals(DRAGON.toString(), entity.getPersistentDataContainer().get(DRAGON_ID, PersistentDataType.STRING));
        assertEquals(73, eggs.eggNumber(entity).orElseThrow());
    }

    @Test void aKillWithoutPlayerDamageDoesNotInventParticipants() {
        List<String> lore = DragonEggSystem.lore(record(74, List.of()), ZoneId.of("UTC"));
        assertTrue(lore.contains("§7Brak przypisanych obrażeń graczy."));
        assertTrue(lore.stream().anyMatch(line -> line.contains("13 grudnia 2026, 23:30")));
    }

    @Test void nameAloneDoesNotCreateAnIdentityOrBlockOrdinaryEggs() throws Exception {
        TestItem ordinary = newItem(Material.DRAGON_EGG);
        ordinary.name = "§5§lJajo smoka Endu #73";
        assertTrue(eggs.eggNumber(ordinary.stack).isEmpty());
        TestBlock block = block(0, 64, 0, Material.DRAGON_EGG);
        BlockPlaceEvent event = placeEvent(block, ordinary.stack);
        eggs.onPlace(event);
        assertFalse(event.isCancelled());
        assertTrue(block.block.getChunk().getPersistentDataContainer().isEmpty());
        verifyNoInteractions(fights);
    }

    @Test void unknownNumberAndMismatchedDragonCannotBePlacedAsTrophies() throws Exception {
        ItemStack unknown = eggs.createEgg(kill);
        items.get(unknown).values.put(NUMBER, 987L);
        BlockPlaceEvent unknownEvent = placeEvent(block(0, 65, 0, Material.DRAGON_EGG), unknown);
        eggs.onPlace(unknownEvent);
        assertTrue(unknownEvent.isCancelled());
        assertTrue(eggs.eggNumber(unknown).isEmpty());

        ItemStack wrongDragon = eggs.createEgg(kill);
        items.get(wrongDragon).values.put(DRAGON_ID, UUID.randomUUID().toString());
        BlockPlaceEvent wrongEvent = placeEvent(block(1, 65, 0, Material.DRAGON_EGG), wrongDragon);
        eggs.onPlace(wrongEvent);
        assertTrue(wrongEvent.isCancelled());
        assertTrue(eggs.eggNumber(wrongDragon).isEmpty());
    }

    @Test void databaseFailureCancelsPlacementBeforeLosingTheItemMetadata() throws Exception {
        ItemStack trophy = eggs.createEgg(kill);
        when(fights.findKillByEggNumber(73)).thenThrow(new SQLException("test unavailable database"));
        TestBlock block = block(0, 66, 0, Material.DRAGON_EGG);
        BlockPlaceEvent event = placeEvent(block, trophy);
        eggs.onPlace(event);
        assertTrue(event.isCancelled());
        assertTrophy(trophy);
        assertTrue(block.block.getChunk().getPersistentDataContainer().isEmpty());
    }

    @Test void durableRecordStillValidatesTheSameItemAfterReopeningSqlite() throws Exception {
        String database = "jdbc:sqlite:" + temp.resolve("dragon-eggs.db");
        ItemStack trophy;
        long number;
        try (Connection db = DriverManager.getConnection(database)) {
            DragonFightStore.initialize(db);
            DragonFightStore real = new DragonFightStore(db, LOGGER);
            real.begin(WORLD, "world_the_end", DRAGON, level -> 200, kill.killedAt().minusSeconds(10));
            real.recordDamage(DRAGON, UUID.randomUUID(), "Alicja", 200);
            DragonFightStore.KillRecord stored = real.finish(DRAGON, kill.killedAt(), kill.eggLocation()).orElseThrow();
            number = stored.eggNumber();
            trophy = new DragonEggSystem(plugin, real).createEgg(stored);
        }
        try (Connection db = DriverManager.getConnection(database)) {
            DragonEggSystem restored = new DragonEggSystem(plugin, new DragonFightStore(db, LOGGER));
            assertEquals(number, restored.eggNumber(trophy).orElseThrow());
            items.get(trophy).values.put(DRAGON_ID, UUID.randomUUID().toString());
            assertTrue(restored.eggNumber(trophy).isEmpty());
        }
    }

    @Test void placementTeleportAcrossChunksFallAndTorchKeepEveryMetadataField() throws Exception {
        TestBlock source = block(-1, 70, -17, Material.DRAGON_EGG);
        place(source);
        TestBlock destination = block(17, 72, -1, Material.AIR);
        BlockFromToEvent teleport = new BlockFromToEvent(source.block, destination.block);
        eggs.onTeleport(teleport);
        source.type.set(Material.AIR);
        destination.type.set(Material.DRAGON_EGG);
        nextTick();
        assertTrue(source.block.getChunk().getPersistentDataContainer().isEmpty());

        FallingBlock falling = falling();
        startFalling(destination, falling);
        // A newly constructed listener reads the serialized entity, without any transient map.
        eggs.close();
        eggs = new DragonEggSystem(plugin, fights);
        Item drop = itemEntity(newItem(Material.DRAGON_EGG).stack);
        EntityDropItemEvent event = new EntityDropItemEvent(falling, drop);
        eggs.onFallingDrop(event);
        assertFalse(event.isCancelled());
        assertTrophy(drop.getItemStack());
        assertEquals(73, eggs.eggNumber(drop).orElseThrow());
    }

    @Test void landingThenRestartAndPistonKeepsOneCanonicalTrophy() throws Exception {
        TestBlock source = block(2, 80, 2, Material.DRAGON_EGG);
        place(source);
        FallingBlock falling = falling();
        startFalling(source, falling);
        TestBlock landing = block(2, 63, 2, Material.AIR);
        EntityChangeBlockEvent land = new EntityChangeBlockEvent(falling, landing.block, blockData(Material.DRAGON_EGG));
        eggs.onFallingChange(land);
        landing.type.set(Material.DRAGON_EGG);
        nextTick();
        eggs.close();
        eggs = new DragonEggSystem(plugin, fights);
        ItemStack trophy = pistonDrop(landing);
        assertTrophy(trophy);
        assertTrue(landing.block.getChunk().getPersistentDataContainer().isEmpty());
        assertEquals(73, eggs.eggNumber(trophy).orElseThrow());
    }

    @Test void physicalDropUsesItsStoredMetadataEvenWhenSqliteIsTemporarilyUnavailable() throws Exception {
        TestBlock source = block(3, 80, 3, Material.DRAGON_EGG);
        place(source);
        when(fights.findKillByEggNumber(73)).thenThrow(new SQLException("test unavailable database"));
        assertTrophy(pistonDrop(source));
    }

    @Test void lateCancelledTeleportRestoresTheSourceAndLeavesTheTargetPlain() {
        TestBlock source = block(1, 75, 1, Material.DRAGON_EGG);
        place(source);
        TestBlock target = block(20, 75, 20, Material.AIR);
        BlockFromToEvent event = new BlockFromToEvent(source.block, target.block);
        eggs.onTeleport(event);
        event.setCancelled(true);
        nextTick();
        assertTrue(target.block.getChunk().getPersistentDataContainer().isEmpty());
        assertTrophy(pistonDrop(source));
    }

    @Test void lateCancelledPlacementCannotEraseANewerPlacementAtTheSameCoordinate() {
        TestBlock block = block(1, 64, 1, Material.DRAGON_EGG);
        BlockPlaceEvent first = placeEvent(block, eggs.createEgg(kill));
        eggs.onPlace(first);
        first.setCancelled(true);
        BlockPlaceEvent second = placeEvent(block, eggs.createEgg(kill));
        eggs.onPlace(second);
        nextTick();
        assertTrophy(pistonDrop(block));
    }

    @Test void lateCancelledPlacementLeavesNoIdentityInTheChunk() {
        TestBlock block = block(1, 64, 1, Material.DRAGON_EGG);
        BlockPlaceEvent event = placeEvent(block, eggs.createEgg(kill));
        eggs.onPlace(event);
        event.setCancelled(true);
        block.type.set(Material.AIR);
        nextTick();
        assertTrue(block.block.getChunk().getPersistentDataContainer().isEmpty());
    }

    @Test void lateCancelledFallingStartReturnsMetadataToTheBlock() {
        TestBlock block = block(1, 64, 1, Material.DRAGON_EGG);
        place(block);
        FallingBlock falling = falling();
        EntityChangeBlockEvent event = new EntityChangeBlockEvent(falling, block.block, blockData(Material.AIR));
        eggs.onFallingChange(event);
        event.setCancelled(true);
        nextTick();
        assertTrue(falling.getPersistentDataContainer().isEmpty());
        assertTrophy(pistonDrop(block));
    }

    @Test void replacementAtTheOldSourceDoesNotStripTheFallingTrophy() {
        TestBlock source = block(1, 80, 1, Material.DRAGON_EGG);
        place(source);
        FallingBlock falling = falling();
        EntityChangeBlockEvent event = new EntityChangeBlockEvent(falling, source.block, blockData(Material.AIR));
        eggs.onFallingChange(event);
        source.type.set(Material.AIR);
        // A second player places a plain egg before next tick's movement confirmation.
        source.type.set(Material.DRAGON_EGG);
        eggs.onPlace(placeEvent(source, newItem(Material.DRAGON_EGG).stack));
        nextTick();
        Item drop = itemEntity(newItem(Material.DRAGON_EGG).stack);
        eggs.onFallingDrop(new EntityDropItemEvent(falling, drop));
        assertTrophy(drop.getItemStack());
        assertTrue(source.block.getChunk().getPersistentDataContainer().isEmpty());
    }

    @Test void lateCancelledLandingDoesNotTagAnEmptyDestination() {
        TestBlock source = block(1, 80, 1, Material.DRAGON_EGG);
        place(source);
        FallingBlock falling = falling();
        startFalling(source, falling);
        TestBlock landing = block(1, 60, 1, Material.AIR);
        EntityChangeBlockEvent event = new EntityChangeBlockEvent(falling, landing.block, blockData(Material.DRAGON_EGG));
        eggs.onFallingChange(event);
        event.setCancelled(true);
        nextTick();
        assertTrue(landing.block.getChunk().getPersistentDataContainer().isEmpty());
    }

    @Test void ordinaryBreakDropReceivesMetadataBeforeCreativeCleanupRuns() {
        TestBlock block = block(5, 64, 5, Material.DRAGON_EGG);
        place(block);
        Player player = mock(Player.class);
        eggs.onBreak(new BlockBreakEvent(block.block, player));
        block.type.set(Material.AIR);
        BlockState old = mock(BlockState.class);
        when(old.getType()).thenReturn(Material.DRAGON_EGG);
        Item drop = itemEntity(newItem(Material.DRAGON_EGG).stack);
        BlockDropItemEvent event = new BlockDropItemEvent(block.block, old, player, new ArrayList<>(List.of(drop)));
        eggs.onPlayerDrop(event);
        nextTick();
        assertTrophy(drop.getItemStack());
        assertTrue(block.block.getChunk().getPersistentDataContainer().isEmpty());
    }

    @Test void creativeBreakDoesNotLeaveMetadataForAFuturePlainEgg() {
        TestBlock block = block(5, 64, 5, Material.DRAGON_EGG);
        place(block);
        BlockBreakEvent event = new BlockBreakEvent(block.block, mock(Player.class));
        event.setDropItems(false);
        eggs.onBreak(event);
        block.type.set(Material.AIR);
        nextTick();
        assertTrue(block.block.getChunk().getPersistentDataContainer().isEmpty());
    }

    private void assertTrophy(ItemStack item) {
        assertEquals(Material.DRAGON_EGG, item.getType());
        assertEquals(1, item.getAmount());
        assertEquals("§5§lJajo smoka Endu #73", item.getItemMeta().getDisplayName());
        assertEquals(DragonEggSystem.lore(kill, ZoneId.of("Europe/Warsaw")), item.getItemMeta().getLore());
        assertEquals(73L, item.getPersistentDataContainer().get(NUMBER, PersistentDataType.LONG));
        assertEquals(DRAGON.toString(), item.getPersistentDataContainer().get(DRAGON_ID, PersistentDataType.STRING));
    }

    private void place(TestBlock block) {
        BlockPlaceEvent event = placeEvent(block, eggs.createEgg(kill));
        eggs.onPlace(event);
        assertFalse(event.isCancelled());
        nextTick();
    }

    private BlockPlaceEvent placeEvent(TestBlock block, ItemStack item) {
        BlockState replaced = mock(BlockState.class);
        return new BlockPlaceEvent(block.block, replaced, block.block, item, mock(Player.class), true, EquipmentSlot.HAND);
    }

    private void startFalling(TestBlock source, FallingBlock falling) {
        EntityChangeBlockEvent event = new EntityChangeBlockEvent(falling, source.block, blockData(Material.AIR));
        eggs.onFallingChange(event);
        assertFalse(event.isCancelled());
        source.type.set(Material.AIR);
        nextTick();
    }

    private ItemStack pistonDrop(TestBlock block) {
        List<ItemStack> drops = new ArrayList<>();
        drops.add(newItem(Material.DRAGON_EGG).stack);
        drops.add(newItem(Material.DRAGON_EGG).stack);
        ItemStack unrelated = newItem(Material.STICK).stack;
        drops.add(unrelated);
        BlockBreakBlockEvent event = new BlockBreakBlockEvent(block.block, mock(Block.class), drops);
        eggs.onPistonDrop(event);
        block.type.set(Material.AIR);
        nextTick();
        assertEquals(2, drops.size());
        assertSame(unrelated, drops.get(1));
        return drops.getFirst();
    }

    private void nextTick() {
        List<Runnable> current = List.copyOf(scheduled);
        scheduled.clear();
        current.forEach(Runnable::run);
    }

    private FallingBlock falling() {
        FallingBlock falling = mock(FallingBlock.class);
        BlockData data = blockData(Material.DRAGON_EGG);
        PersistentDataContainer persistent = pdc(new HashMap<>());
        when(falling.getBlockData()).thenReturn(data);
        when(falling.getPersistentDataContainer()).thenReturn(persistent);
        return falling;
    }

    private BlockData blockData(Material material) {
        BlockData data = mock(BlockData.class);
        when(data.getMaterial()).thenReturn(material);
        return data;
    }

    private Item itemEntity(ItemStack stack) {
        Item entity = mock(Item.class);
        AtomicReference<ItemStack> contents = new AtomicReference<>(stack);
        PersistentDataContainer persistent = pdc(new HashMap<>());
        when(entity.getItemStack()).thenAnswer(call -> contents.get());
        doAnswer(call -> { contents.set(call.getArgument(0)); return null; }).when(entity).setItemStack(any());
        when(entity.getPersistentDataContainer()).thenReturn(persistent);
        return entity;
    }

    private record TestBlock(Block block, AtomicReference<Material> type) { }

    private TestBlock block(int x, int y, int z, Material material) {
        Block block = mock(Block.class);
        AtomicReference<Material> type = new AtomicReference<>(material);
        Chunk chunk = chunks.computeIfAbsent((x >> 4) + ":" + (z >> 4), ignored -> {
            Chunk created = mock(Chunk.class);
            PersistentDataContainer persistent = pdc(new HashMap<>());
            when(created.getPersistentDataContainer()).thenReturn(persistent);
            return created;
        });
        when(block.getType()).thenAnswer(call -> type.get());
        when(block.getX()).thenReturn(x); when(block.getY()).thenReturn(y); when(block.getZ()).thenReturn(z);
        when(block.getWorld()).thenReturn(world); when(block.getChunk()).thenReturn(chunk);
        return new TestBlock(block, type);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private PersistentDataContainer pdc(Map<NamespacedKey, Object> values) {
        PersistentDataContainer data = mock(PersistentDataContainer.class);
        when(data.has(any(NamespacedKey.class))).thenAnswer(call -> values.containsKey(call.getArgument(0)));
        when(data.get(any(NamespacedKey.class), any(PersistentDataType.class))).thenAnswer(call -> {
            Object value = values.get(call.getArgument(0));
            PersistentDataType type = call.getArgument(1);
            return value != null && type.getPrimitiveType().isInstance(value) ? value : null;
        });
        when(data.isEmpty()).thenAnswer(call -> values.isEmpty());
        when(data.getKeys()).thenAnswer(call -> values.keySet());
        doAnswer(call -> { values.put(call.getArgument(0), call.getArgument(2)); return null; })
                .when(data).set(any(NamespacedKey.class), any(PersistentDataType.class), any());
        doAnswer(call -> { values.remove(call.getArgument(0)); return null; }).when(data).remove(any(NamespacedKey.class));
        return data;
    }

    private record FrozenItem(Material material, String name, List<String> lore, Map<NamespacedKey, Object> values) { }

    private final class TestItem {
        private final ItemStack stack = mock(ItemStack.class);
        private final ItemMeta meta = mock(ItemMeta.class);
        private final Map<NamespacedKey, Object> values = new HashMap<>();
        private String name = "";
        private List<String> lore = List.of();
        private int amount = 1;

        private TestItem(Material material) {
            PersistentDataContainer persistent = pdc(values);
            when(stack.getType()).thenReturn(material);
            when(stack.getAmount()).thenAnswer(call -> amount);
            doAnswer(call -> { amount = call.getArgument(0); return null; }).when(stack).setAmount(anyInt());
            when(stack.getItemMeta()).thenReturn(meta);
            when(stack.getPersistentDataContainer()).thenReturn(persistent);
            when(meta.getPersistentDataContainer()).thenReturn(persistent);
            when(meta.getDisplayName()).thenAnswer(call -> name);
            when(meta.getLore()).thenAnswer(call -> lore);
            doAnswer(call -> { name = call.getArgument(0); return null; }).when(meta).setDisplayName(anyString());
            doAnswer(call -> { lore = List.copyOf(call.getArgument(0)); return null; }).when(meta).setLore(anyList());
            when(stack.serializeAsBytes()).thenAnswer(call -> {
                int id = serialized.size() + 1;
                serialized.put(id, new FrozenItem(material, name, List.copyOf(lore), new HashMap<>(values)));
                return ByteBuffer.allocate(4).putInt(id).array();
            });
        }
    }

    private TestItem newItem(Material material) {
        TestItem item = new TestItem(material);
        items.put(item.stack, item);
        return item;
    }

    private DragonFightStore.KillRecord record(long number, List<DragonFightStore.Participant> participants) {
        return new DragonFightStore.KillRecord(DRAGON, WORLD, "world_the_end", 4, 600, number,
                Instant.parse("2026-12-13T23:30:00Z"), 210, participants,
                new DragonFightStore.EggLocation(WORLD, 4.5, 66, 0.5));
    }
}
