package pl.dailyquests;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.BrewEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.BrewerInventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class BrewingQuestListenerTest {
    private static final NamespacedKey KEY = new NamespacedKey("dailyquests", "quest_brewed");
    private final Queue<Runnable> nextTick = new ArrayDeque<>();
    private final AtomicInteger awards = new AtomicInteger();
    private final AtomicReference<String> day = new AtomicReference<>("2026-12-13");
    private final AtomicReference<ItemStack> cursor = new AtomicReference<>();
    private final ItemStack[] standItems = new ItemStack[5];
    private final ItemStack[] playerItems = new ItemStack[43];
    private BrewingQuestListener listener;
    private Player player;
    private BrewerInventory brewer;
    private InventoryView view;

    @BeforeEach
    void setUp() {
        Plugin plugin = mock(Plugin.class);
        Server server = mock(Server.class);
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        when(plugin.getName()).thenReturn("DailyQuests");
        when(plugin.namespace()).thenReturn("dailyquests");
        when(plugin.getServer()).thenReturn(server);
        when(server.getScheduler()).thenReturn(scheduler);
        when(scheduler.runTask(eq(plugin), any(Runnable.class))).thenAnswer(invocation -> {
            nextTick.add(invocation.getArgument(1));
            return mock(BukkitTask.class);
        });
        listener = new BrewingQuestListener(plugin, day::get, ignored -> awards.incrementAndGet());

        player = mock(Player.class);
        when(player.isOnline()).thenReturn(true);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        World world = mock(World.class);
        when(world.getUID()).thenReturn(UUID.randomUUID());
        when(player.getWorld()).thenReturn(world);
        when(player.getItemOnCursor()).thenAnswer(ignored -> cursor.get());
        doAnswer(invocation -> { cursor.set(invocation.getArgument(0)); return null; })
                .when(player).setItemOnCursor(any(ItemStack.class));

        PlayerInventory inventory = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getSize()).thenReturn(playerItems.length);
        when(inventory.getContents()).thenAnswer(ignored -> playerItems.clone());
        when(inventory.getItem(anyInt())).thenAnswer(invocation -> playerItems[invocation.getArgument(0, Integer.class)]);
        doAnswer(invocation -> {
            playerItems[invocation.getArgument(0, Integer.class)] = invocation.getArgument(1);
            return null;
        }).when(inventory).setItem(anyInt(), any(ItemStack.class));

        brewer = mock(BrewerInventory.class);
        when(brewer.getItem(anyInt())).thenAnswer(invocation -> standItems[invocation.getArgument(0, Integer.class)]);
        view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(brewer);
    }

    @Test
    void onlyChangedBrewResultsReceiveDistinctMarkersWithoutEditingInputs() {
        ItemStack input = potion(null);
        ItemStack changed = potion(null);
        ItemStack unchanged = potion("older-token");
        standItems[0] = input;
        standItems[1] = unchanged;
        standItems[2] = potion(null);
        when(unchanged.isSimilar(unchanged)).thenReturn(true);
        List<ItemStack> results = new ArrayList<>(List.of(changed, unchanged, potion(null)));
        BrewEvent event = mock(BrewEvent.class);
        when(event.getContents()).thenReturn(brewer);
        when(event.getResults()).thenReturn(results);

        listener.onBrew(event);

        assertNotNull(marker(results.get(0)));
        assertNotNull(marker(results.get(2)));
        assertNotEquals(marker(results.get(0)), marker(results.get(2)));
        assertSame(unchanged, results.get(1));
        assertEquals("older-token", marker(results.get(1)));
        assertNull(marker(input));
        assertNull(marker(changed));
    }

    @Test
    void cancelledBrewingDoesNotMarkResults() {
        BrewEvent event = mock(BrewEvent.class);
        when(event.isCancelled()).thenReturn(true);
        listener.onBrew(event);
        verify(event, never()).getResults();
    }

    private static Stream<Arguments> transfers() {
        return Stream.of(
                Arguments.of(InventoryAction.PICKUP_ALL, -1),
                Arguments.of(InventoryAction.PICKUP_HALF, -1),
                Arguments.of(InventoryAction.PICKUP_ONE, -1),
                Arguments.of(InventoryAction.PICKUP_SOME, -1),
                Arguments.of(InventoryAction.SWAP_WITH_CURSOR, -1),
                Arguments.of(InventoryAction.MOVE_TO_OTHER_INVENTORY, 12),
                Arguments.of(InventoryAction.HOTBAR_SWAP, 0),
                Arguments.of(InventoryAction.HOTBAR_SWAP, 40),
                Arguments.of(InventoryAction.COLLECT_TO_CURSOR, -1));
    }

    @ParameterizedTest
    @MethodSource("transfers")
    void successfulTransfersCountOnceAndStripTheirMarker(InventoryAction action, int destination) {
        standItems[0] = potion("fresh");
        listener.onTake(click(action));
        receive(destination);
        flush();
        assertEquals(1, awards.get());
        assertNull(marker(destination < 0 ? cursor.get() : playerItems[destination]));
    }

    @Test
    void failedShiftClickWithBottleStillInStandDoesNotCount() {
        standItems[0] = potion("fresh");
        listener.onTake(click(InventoryAction.MOVE_TO_OTHER_INVENTORY));
        flush();
        assertEquals(0, awards.get());
        assertEquals("fresh", marker(standItems[0]));
    }

    @Test
    void hopperRemovalWithoutReceiptByPlayerDoesNotCount() {
        standItems[0] = potion("fresh");
        listener.onTake(click(InventoryAction.PICKUP_ALL));
        standItems[0] = null;
        flush();
        assertEquals(0, awards.get());
    }

    @Test
    void cancellationByLaterListenerDoesNotCountOrConsumeToken() {
        standItems[0] = potion("fresh");
        InventoryClickEvent event = click(InventoryAction.PICKUP_ALL);
        listener.onTake(event);
        when(event.isCancelled()).thenReturn(true);
        // Even if another plugin moves the item, this cancelled click grants nothing.
        receive(-1);
        flush();
        assertEquals(0, awards.get());
        assertEquals("fresh", marker(cursor.get()));
    }

    @Test
    void cancelledClickDoesNotScheduleWork() {
        InventoryClickEvent event = click(InventoryAction.PICKUP_ALL);
        when(event.isCancelled()).thenReturn(true);
        listener.onTake(event);
        assertTrue(nextTick.isEmpty());
    }

    @Test
    void repeatedClicksInOneTickCannotCountOneBottleTwice() {
        standItems[0] = potion("fresh");
        listener.onTake(click(InventoryAction.PICKUP_ALL));
        listener.onTake(click(InventoryAction.PICKUP_ALL));
        receive(-1);
        flush();
        assertEquals(1, awards.get());
    }

    @Test
    void reinsertingAnAlreadyCountedPotionCannotGiveMoreProgress() {
        standItems[0] = potion("fresh");
        listener.onTake(click(InventoryAction.PICKUP_ALL));
        receive(-1);
        flush();
        standItems[0] = cursor.getAndSet(null);
        listener.onTake(click(InventoryAction.PICKUP_ALL));
        receive(-1);
        flush();
        assertEquals(1, awards.get());
    }

    @Test
    void movingBottleBetweenStandSlotsIsNotAnExtraction() {
        standItems[0] = potion("fresh");
        listener.onTake(click(InventoryAction.PICKUP_ALL));
        standItems[1] = standItems[0];
        standItems[0] = null;
        flush();
        assertEquals(0, awards.get());
    }

    @Test
    void crossingMidnightDuringTransferCannotCountForTheNextDay() {
        standItems[0] = potion("fresh");
        listener.onTake(click(InventoryAction.PICKUP_ALL));
        receive(-1);
        day.set("2026-12-14");
        flush();
        assertEquals(0, awards.get());
        assertNull(marker(cursor.get()));
    }

    @Test
    void changingWorldDuringTransferCannotCountInTheNewWorld() {
        standItems[0] = potion("fresh");
        listener.onTake(click(InventoryAction.PICKUP_ALL));
        receive(-1);
        World otherWorld = mock(World.class);
        when(otherWorld.getUID()).thenReturn(UUID.randomUUID());
        when(player.getWorld()).thenReturn(otherWorld);
        flush();
        assertEquals(0, awards.get());
        assertNull(marker(cursor.get()));
    }

    @Test
    void changingToCreativeBeforeCompletionConsumesWithoutCounting() {
        standItems[0] = potion("fresh");
        listener.onTake(click(InventoryAction.PICKUP_ALL));
        receive(-1);
        when(player.getGameMode()).thenReturn(GameMode.CREATIVE);
        flush();
        assertEquals(0, awards.get());
        assertNull(marker(cursor.get()));
    }

    @Test
    void startingInCreativeCannotBankProgressBySwitchingToSurvival() {
        when(player.getGameMode()).thenReturn(GameMode.CREATIVE);
        standItems[0] = potion("fresh");
        listener.onTake(click(InventoryAction.PICKUP_ALL));
        receive(-1);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        flush();
        assertEquals(0, awards.get());
        assertNull(marker(cursor.get()));
    }

    @Test
    void logoutBeforeCompletionDoesNotCount() {
        standItems[0] = potion("fresh");
        listener.onTake(click(InventoryAction.PICKUP_ALL));
        receive(-1);
        when(player.isOnline()).thenReturn(false);
        flush();
        assertEquals(0, awards.get());
    }

    @Test
    void unbrewedPotionOrNoOpClickDoesNotScheduleWork() {
        standItems[0] = potion(null);
        listener.onTake(click(InventoryAction.PICKUP_ALL));
        standItems[0] = potion("fresh");
        listener.onTake(click(InventoryAction.NOTHING));
        listener.onTake(click(InventoryAction.PLACE_ALL));
        assertTrue(nextTick.isEmpty());
    }

    private InventoryClickEvent click(InventoryAction action) {
        InventoryClickEvent event = mock(InventoryClickEvent.class);
        when(event.getWhoClicked()).thenReturn(player);
        when(event.getView()).thenReturn(view);
        when(event.getAction()).thenReturn(action);
        when(event.getClickedInventory()).thenReturn(brewer);
        when(event.getSlot()).thenReturn(0);
        return event;
    }

    private void receive(int destination) {
        if (destination < 0) cursor.set(standItems[0]);
        else playerItems[destination] = standItems[0];
        standItems[0] = null;
    }

    private void flush() {
        while (!nextTick.isEmpty()) nextTick.remove().run();
    }

    private static String marker(ItemStack item) {
        if (item == null) return null;
        return item.getItemMeta().getPersistentDataContainer().get(KEY, PersistentDataType.STRING);
    }

    private static ItemStack potion(String token) {
        Map<NamespacedKey, String> data = new HashMap<>();
        if (token != null) data.put(KEY, token);
        return potionWithData(data);
    }

    private static ItemStack potionWithData(Map<NamespacedKey, String> initialData) {
        Map<NamespacedKey, String> data = new HashMap<>(initialData);
        PersistentDataContainer container = mock(PersistentDataContainer.class);
        when(container.get(any(NamespacedKey.class), eq(PersistentDataType.STRING)))
                .thenAnswer(invocation -> data.get(invocation.getArgument(0)));
        doAnswer(invocation -> {
            data.put(invocation.getArgument(0), invocation.getArgument(2));
            return null;
        }).when(container).set(any(NamespacedKey.class), eq(PersistentDataType.STRING), anyString());
        doAnswer(invocation -> { data.remove(invocation.getArgument(0)); return null; })
                .when(container).remove(any(NamespacedKey.class));
        PotionMeta meta = mock(PotionMeta.class);
        when(meta.getPersistentDataContainer()).thenReturn(container);
        ItemStack item = mock(ItemStack.class);
        when(item.getAmount()).thenReturn(1);
        when(item.getItemMeta()).thenReturn(meta);
        when(item.clone()).thenAnswer(ignored -> potionWithData(data));
        return item;
    }
}
