package pl.dailyquests;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ArchaeologyQuestListenerTest {
    private final List<Player> awards = new ArrayList<>();
    private final ArchaeologyQuestListener listener = new ArchaeologyQuestListener(awards::add);
    private Player player;
    private Block block;
    private BlockState before;
    private BlockDropItemEvent event;

    @BeforeEach
    void setUp() {
        player = mock(Player.class);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        block = mock(Block.class);
        when(block.getType()).thenReturn(Material.SUSPICIOUS_SAND);
        before = mock(BlockState.class);
        when(before.getType()).thenReturn(Material.SUSPICIOUS_SAND);
        event = mock(BlockDropItemEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.getBlock()).thenReturn(block);
        when(event.getBlockState()).thenReturn(before);
        ItemStack treasure = mock(ItemStack.class);
        when(treasure.getAmount()).thenReturn(1);
        // isAir() on a real Material needs the live Paper block registry.
        when(treasure.getType()).thenReturn(mock(Material.class));
        Item item = mock(Item.class);
        when(item.getItemStack()).thenReturn(treasure);
        when(event.getItems()).thenReturn(List.of(item));
    }

    @ParameterizedTest
    @EnumSource(value = Material.class, names = {"SUSPICIOUS_SAND", "SUSPICIOUS_GRAVEL"})
    void completedBrushingAwardsThePlayerFromTheActualDropEvent(Material material) {
        when(block.getType()).thenReturn(material);
        when(before.getType()).thenReturn(material);
        listener.onBrushDrop(event);
        assertEquals(List.of(player), awards);
    }

    @Test
    void cancelledDropDoesNotCount() {
        when(event.isCancelled()).thenReturn(true);
        listener.onBrushDrop(event);
        assertTrue(awards.isEmpty());
    }

    @Test
    void noFindDoesNotCount() {
        when(event.getItems()).thenReturn(List.of());
        listener.onBrushDrop(event);
        assertTrue(awards.isEmpty());
    }

    @Test
    void miningSuspiciousSandDoesNotCountEvenIfAnotherPluginAddsDrops() {
        when(block.getType()).thenReturn(Material.AIR);
        listener.onBrushDrop(event);
        assertTrue(awards.isEmpty());
    }

    @Test
    void replacingSuspiciousSandWithOrdinarySandDoesNotCount() {
        when(block.getType()).thenReturn(Material.SAND);
        listener.onBrushDrop(event);
        assertTrue(awards.isEmpty());
    }

    @Test
    void anUnrelatedBlockDropDoesNotCount() {
        when(block.getType()).thenReturn(Material.STONE);
        when(before.getType()).thenReturn(Material.STONE);
        listener.onBrushDrop(event);
        assertTrue(awards.isEmpty());
    }

    @ParameterizedTest
    @EnumSource(value = GameMode.class, names = {"CREATIVE", "ADVENTURE", "SPECTATOR"})
    void onlySurvivalCanCount(GameMode mode) {
        when(player.getGameMode()).thenReturn(mode);
        listener.onBrushDrop(event);
        assertTrue(awards.isEmpty());
    }
}
