package pl.dailyquests;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WorldRewardDeliveryTest {
    private Player player;
    private PlayerInventory inventory;
    private World world;
    private final AtomicReference<ItemStack[]> storage = new AtomicReference<>();

    @BeforeEach void setUp() {
        player = mock(Player.class);
        inventory = mock(PlayerInventory.class);
        world = mock(World.class);
        when(player.getInventory()).thenReturn(inventory);
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(new Location(world, 0, 64, 0));
        storage.set(new ItemStack[3]);
        when(inventory.getStorageContents()).thenAnswer(ignored -> storage.get());
        doAnswer(call -> { storage.set(call.getArgument(0)); return null; })
                .when(inventory).setStorageContents(any(ItemStack[].class));
    }

    @Test void failedItemPaymentRestoresExactMetadataAndEveryStorageSlot() {
        ItemMeta named = mock(ItemMeta.class);
        storage.set(new ItemStack[]{stack(Material.IRON_INGOT, 32, named), stack(Material.DIAMOND, 3, null), null});
        WorldRewardDelivery delivery = new WorldRewardDelivery(player);
        delivery.remove(Material.IRON_INGOT, 20);
        assertEquals(12, storage.get()[0].getAmount());
        assertSame(named, storage.get()[0].getItemMeta());
        storage.get()[1].setAmount(1);

        delivery.restore();

        assertEquals(32, storage.get()[0].getAmount());
        assertSame(named, storage.get()[0].getItemMeta());
        assertEquals(3, storage.get()[1].getAmount());
        assertNull(storage.get()[2]);
    }

    @Test void insufficientItemPaymentDoesNotPartiallyRemoveStacks() {
        storage.set(new ItemStack[]{stack(Material.GOLD_INGOT, 3, null), null, null});
        WorldRewardDelivery delivery = new WorldRewardDelivery(player);
        assertThrows(IllegalStateException.class, () -> delivery.remove(Material.GOLD_INGOT, 16));
        assertEquals(3, storage.get()[0].getAmount());
        verify(inventory, never()).setStorageContents(any(ItemStack[].class));
    }

    @Test void mapOverflowFailsWithoutDroppingAFreeMapIntoTheWorld() {
        ItemStack map = stack(Material.FILLED_MAP, 1, null);
        when(inventory.addItem(map)).thenReturn(new HashMap<>(Map.of(0, map)));
        WorldRewardDelivery delivery = new WorldRewardDelivery(player);
        assertThrows(IllegalStateException.class, () -> delivery.add(map, false));
        verifyNoInteractions(world);
    }

    @Test void soupOverflowIsRemovedIfLaterDeliveryOrCommitFails() {
        ItemStack stew = stack(Material.MUSHROOM_STEW, 1, null);
        Item dropped = mock(Item.class);
        when(dropped.isValid()).thenReturn(true);
        when(inventory.addItem(stew)).thenReturn(new HashMap<>(Map.of(0, stew)));
        when(world.dropItemNaturally(any(Location.class), same(stew))).thenReturn(dropped);
        WorldRewardDelivery delivery = new WorldRewardDelivery(player);
        delivery.add(stew, true);

        delivery.restore();

        verify(dropped).remove();
        assertEquals(3, storage.get().length);
    }

    @Test void cancelledDropFailsInsteadOfConsumingDailySoupClaim() {
        ItemStack stew = stack(Material.MUSHROOM_STEW, 1, null);
        Item rejected = mock(Item.class);
        when(inventory.addItem(stew)).thenReturn(new HashMap<>(Map.of(0, stew)));
        when(world.dropItemNaturally(any(Location.class), same(stew))).thenReturn(rejected);
        WorldRewardDelivery delivery = new WorldRewardDelivery(player);
        assertThrows(IllegalStateException.class, () -> delivery.add(stew, true));
        delivery.restore();
        verify(rejected).remove();
    }

    private static ItemStack stack(Material material, int amount, ItemMeta meta) {
        ItemStack stack = mock(ItemStack.class);
        AtomicInteger count = new AtomicInteger(amount);
        when(stack.getType()).thenReturn(material);
        when(stack.getAmount()).thenAnswer(ignored -> count.get());
        doAnswer(call -> { count.set(call.getArgument(0)); return null; }).when(stack).setAmount(anyInt());
        when(stack.getItemMeta()).thenReturn(meta);
        when(stack.clone()).thenAnswer(ignored -> stack(material, count.get(), meta));
        return stack;
    }
}
