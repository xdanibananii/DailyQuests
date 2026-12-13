package pl.dailyquests;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.destroystokyo.paper.event.player.PlayerRecipeBookClickEvent;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.view.AnvilView;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class InventoryQuestListenerTest {
    private record Crafted(Material material, int amount) {}
    private final Queue<Runnable> tasks = new ArrayDeque<>();
    private final List<Crafted> crafts = new ArrayList<>();
    private final AtomicInteger anvils = new AtomicInteger();
    private final AtomicReference<String> day = new AtomicReference<>("2026-12-13");
    private final AtomicReference<ItemStack> cursor = new AtomicReference<>();
    private final AtomicInteger levels = new AtomicInteger(10);
    private final ItemStack[] storage = new ItemStack[43];
    private final ItemStack[] matrix = new ItemStack[9];
    private final ItemStack[] anvilItems = new ItemStack[3];
    private InventoryQuestListener listener;
    private Player player;
    private CraftingInventory crafting;
    private AnvilView anvilView;

    @BeforeEach
    void setUp() {
        Plugin plugin = mock(Plugin.class);
        Server server = mock(Server.class);
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getScheduler()).thenReturn(scheduler);
        when(scheduler.runTask(eq(plugin), any(Runnable.class))).thenAnswer(invocation -> {
            tasks.add(invocation.getArgument(1));
            return mock(BukkitTask.class);
        });
        listener = new InventoryQuestListener(plugin, day::get,
                (who, material, amount) -> { assertSame(player, who); crafts.add(new Crafted(material, amount)); },
                who -> { assertSame(player, who); anvils.incrementAndGet(); });
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.isOnline()).thenReturn(true);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(player.getLevel()).thenAnswer(ignored -> levels.get());
        when(player.getItemOnCursor()).thenAnswer(ignored -> cursor.get());
        World world = mock(World.class);
        when(world.getUID()).thenReturn(UUID.randomUUID());
        when(player.getWorld()).thenReturn(world);
        PlayerInventory inventory = mock(PlayerInventory.class);
        when(inventory.getContents()).thenAnswer(ignored -> storage.clone());
        when(player.getInventory()).thenReturn(inventory);
        crafting = mock(CraftingInventory.class);
        when(crafting.getMatrix()).thenAnswer(ignored -> matrix.clone());
        AnvilInventory anvil = mock(AnvilInventory.class);
        when(anvil.getItem(anyInt())).thenAnswer(invocation -> anvilItems[invocation.getArgument(0, Integer.class)]);
        anvilView = mock(AnvilView.class);
        when(anvilView.getTopInventory()).thenReturn(anvil);
        when(anvilView.getRepairCost()).thenReturn(2);
    }

    @Test
    void emptyAnvilOutputDoesNotCount() {
        InventoryClickEvent event = anvilClick();
        when(event.getCurrentItem()).thenReturn(null);
        listener.onAnvil(event);
        assertTrue(tasks.isEmpty());
    }

    @Test
    void insufficientLevelsDoNotCount() {
        levels.set(1);
        listener.onAnvil(anvilClick());
        assertTrue(tasks.isEmpty());
    }

    @Test
    void successfulAnvilRequiresPaidCostConsumedInputAndReceivedResult() {
        listener.onAnvil(anvilClick());
        completeAnvil();
        flush();
        assertEquals(1, anvils.get());
    }

    @Test
    void resultClickWithoutInventoryChangesDoesNotCount() {
        listener.onAnvil(anvilClick());
        flush();
        assertEquals(0, anvils.get());
    }

    @Test
    void receivingAnotherItemWithoutInputConsumptionDoesNotCount() {
        listener.onAnvil(anvilClick());
        storage[0] = stack(Material.IRON_PICKAXE, 1);
        levels.set(8);
        flush();
        assertEquals(0, anvils.get());
    }

    @Test
    void removedInputAndReceivedOutputWithoutPayingTheCostDoNotCount() {
        listener.onAnvil(anvilClick());
        anvilItems[0] = null;
        storage[0] = stack(Material.IRON_PICKAXE, 1);
        flush();
        assertEquals(0, anvils.get());
    }

    @Test
    void laterAnvilCancellationDoesNotCount() {
        InventoryClickEvent event = anvilClick();
        listener.onAnvil(event);
        completeAnvil();
        when(event.isCancelled()).thenReturn(true);
        flush();
        assertEquals(0, anvils.get());
    }

    @Test
    void repeatedAnvilClicksBeforeOneTransferCountAtMostOnce() {
        InventoryClickEvent event = anvilClick();
        listener.onAnvil(event);
        listener.onAnvil(event);
        completeAnvil();
        flush();
        assertEquals(1, anvils.get());
    }

    @Test
    void shiftCraftCountsTheWholeActualBatch() {
        matrix[0] = stack(Material.OAK_LOG, 16);
        listener.onCraft(craftClick(InventoryAction.MOVE_TO_OTHER_INVENTORY));
        matrix[0] = null;
        storage[0] = stack(Material.OAK_PLANKS, 64);
        flush();
        assertEquals(List.of(new Crafted(Material.OAK_PLANKS, 64)), crafts);
    }

    @Test
    void twoCraftsInOneTickHaveDisjointSnapshotsAndOneProgressWrite() {
        matrix[0] = stack(Material.OAK_LOG, 2);
        CraftItemEvent first = craftClick(InventoryAction.PICKUP_ALL);
        listener.onBeforeClick(first);
        listener.onCraft(first);
        matrix[0] = stack(Material.OAK_LOG, 1);
        cursor.set(stack(Material.OAK_PLANKS, 4));
        CraftItemEvent second = craftClick(InventoryAction.PICKUP_ALL);
        listener.onBeforeClick(second);
        listener.onCraft(second);
        matrix[0] = null;
        cursor.set(stack(Material.OAK_PLANKS, 8));
        assertEquals(1, tasks.size());
        flush();
        assertEquals(List.of(new Crafted(Material.OAK_PLANKS, 8)), crafts);
    }

    @Test
    void recipeBookRefillWithinOneTickDoesNotHideAlreadyConsumedIngredients() {
        matrix[0] = stack(Material.OAK_LOG, 1);
        listener.onCraft(craftClick(InventoryAction.MOVE_TO_OTHER_INVENTORY));
        matrix[0] = null;
        storage[0] = stack(Material.OAK_PLANKS, 4);
        PlayerRecipeBookClickEvent refill = mock(PlayerRecipeBookClickEvent.class);
        when(refill.getPlayer()).thenReturn(player);
        listener.onRecipeRefill(refill);
        matrix[0] = stack(Material.OAK_LOG, 2);
        listener.onCraft(craftClick(InventoryAction.MOVE_TO_OTHER_INVENTORY));
        matrix[0] = null;
        storage[0] = stack(Material.OAK_PLANKS, 12);
        flush();
        assertEquals(List.of(new Crafted(Material.OAK_PLANKS, 12)), crafts);
    }

    @Test
    void laterCraftCancellationDoesNotCount() {
        matrix[0] = stack(Material.OAK_LOG, 1);
        CraftItemEvent event = craftClick(InventoryAction.PICKUP_ALL);
        listener.onCraft(event);
        matrix[0] = null;
        cursor.set(stack(Material.OAK_PLANKS, 4));
        when(event.isCancelled()).thenReturn(true);
        flush();
        assertTrue(crafts.isEmpty());
    }

    @Test
    void acquiringMatchingItemsWithoutCraftingDoesNotCount() {
        matrix[0] = stack(Material.OAK_LOG, 1);
        listener.onCraft(craftClick(InventoryAction.MOVE_TO_OTHER_INVENTORY));
        storage[0] = stack(Material.OAK_PLANKS, 64);
        flush();
        assertTrue(crafts.isEmpty());
    }

    @Test
    void unrelatedPickupsCannotExceedTheActuallyConsumedRecipeCount() {
        matrix[0] = stack(Material.OAK_LOG, 2);
        listener.onCraft(craftClick(InventoryAction.MOVE_TO_OTHER_INVENTORY));
        matrix[0] = null;
        storage[0] = stack(Material.OAK_PLANKS, 64);
        flush();
        assertEquals(List.of(new Crafted(Material.OAK_PLANKS, 8)), crafts);
    }

    @ParameterizedTest
    @ValueSource(strings = {"day", "world", "mode", "offline"})
    void changedContextCannotCountForAnotherQuestContext(String change) {
        matrix[0] = stack(Material.OAK_LOG, 1);
        listener.onCraft(craftClick(InventoryAction.PICKUP_ALL));
        matrix[0] = null;
        cursor.set(stack(Material.OAK_PLANKS, 4));
        switch (change) {
            case "day" -> day.set("2026-12-14");
            case "world" -> {
                World otherWorld = mock(World.class);
                when(otherWorld.getUID()).thenReturn(UUID.randomUUID());
                when(player.getWorld()).thenReturn(otherWorld);
            }
            case "mode" -> when(player.getGameMode()).thenReturn(GameMode.CREATIVE);
            case "offline" -> when(player.isOnline()).thenReturn(false);
        }
        flush();
        assertTrue(crafts.isEmpty());
    }

    @Test
    void fullInventoryWithUnchangedMatrixDoesNotCount() {
        matrix[0] = stack(Material.OAK_LOG, 1);
        listener.onCraft(craftClick(InventoryAction.MOVE_TO_OTHER_INVENTORY));
        flush();
        assertTrue(crafts.isEmpty());
    }

    private CraftItemEvent craftClick(InventoryAction action) {
        ItemStack result = stack(Material.OAK_PLANKS, 4);
        CraftItemEvent event = mock(CraftItemEvent.class);
        when(event.getWhoClicked()).thenReturn(player);
        when(event.getAction()).thenReturn(action);
        when(event.getCurrentItem()).thenReturn(result);
        when(event.getInventory()).thenReturn(crafting);
        return event;
    }

    private InventoryClickEvent anvilClick() {
        anvilItems[0] = stack(Material.IRON_PICKAXE, 1);
        ItemStack result = stack(Material.IRON_PICKAXE, 1);
        InventoryClickEvent event = mock(InventoryClickEvent.class);
        when(event.getWhoClicked()).thenReturn(player);
        when(event.getRawSlot()).thenReturn(2);
        when(event.getAction()).thenReturn(InventoryAction.PICKUP_ALL);
        when(event.getCurrentItem()).thenReturn(result);
        when(event.getView()).thenReturn(anvilView);
        return event;
    }

    private void completeAnvil() {
        anvilItems[0] = null;
        storage[0] = stack(Material.IRON_PICKAXE, 1);
        levels.set(8);
    }

    private void flush() {
        while (!tasks.isEmpty()) tasks.remove().run();
    }

    private static ItemStack stack(Material material, int amount) {
        ItemStack item = mock(ItemStack.class);
        when(item.getType()).thenReturn(material);
        when(item.getAmount()).thenReturn(amount);
        when(item.isSimilar(any())).thenAnswer(invocation -> {
            ItemStack other = invocation.getArgument(0);
            return other != null && other.getType() == material;
        });
        when(item.clone()).thenAnswer(ignored -> stack(material, amount));
        return item;
    }
}
