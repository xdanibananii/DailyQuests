package pl.dailyquests;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ContractStorageNpcTest {
    @TempDir Path directory;
    private Connection db;
    private MockedStatic<Bukkit> bukkit;
    private QuestNpcSystem quests;
    private FilipNpcSystem storage;
    private final Queue<Runnable> tasks = new ArrayDeque<>();

    @BeforeEach void setUp() throws Exception {
        db = DriverManager.getConnection("jdbc:sqlite::memory:");
        DailyQuestsPlugin plugin = mock(DailyQuestsPlugin.class);
        when(plugin.database()).thenReturn(db);
        when(plugin.namespace()).thenReturn("dailyquests");
        when(plugin.getDataFolder()).thenReturn(directory.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(plugin.questDay()).thenReturn("2026-12-13");
        String pool = "contracts:\n  sample:\n    item: STONE\n";
        Files.writeString(directory.resolve("npc_quests.yml"), pool);
        when(plugin.getResource("npc_quests.yml")).thenAnswer(ignored ->
                new ByteArrayInputStream(pool.getBytes(StandardCharsets.UTF_8)));
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        when(scheduler.runTask(eq(plugin), any(Runnable.class))).thenAnswer(call -> {
            tasks.add(call.getArgument(1));
            return null;
        });
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
        quests = new QuestNpcSystem(plugin, mock(CrateSystem.class));
        storage = new FilipNpcSystem(plugin);
    }

    @AfterEach void close() throws Exception {
        if (bukkit != null) bukkit.close();
        if (db != null) db.close();
    }

    @Test void cancelledSpawnPreservesTheExistingNpcAndItsOriginalFile() throws Exception {
        World world = mock(World.class);
        when(world.getName()).thenReturn("world");
        Chunk chunk = mock(Chunk.class);
        when(chunk.load()).thenReturn(true);
        when(world.getChunkAt(anyInt(), anyInt())).thenReturn(chunk);
        Villager previous = mock(Villager.class), cancelled = mock(Villager.class);
        when(previous.getUniqueId()).thenReturn(UUID.randomUUID());
        PersistentDataContainer data = mock(PersistentDataContainer.class);
        when(previous.getPersistentDataContainer()).thenReturn(data);
        when(data.has(any(NamespacedKey.class), eq(PersistentDataType.BYTE))).thenReturn(true);
        when(world.getEntities()).thenReturn(List.of(previous));
        when(world.spawnEntity(any(Location.class), eq(EntityType.VILLAGER))).thenReturn(cancelled);
        when(cancelled.isValid()).thenReturn(false);
        bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(world);
        bukkit.when(Bukkit::getWorlds).thenReturn(List.of(world));
        String original = "world: world\nx: 1.0\ny: 64.0\nz: 2.0\nname: Custom keeper\nuuid: "
                + previous.getUniqueId() + "\n";
        Files.writeString(directory.resolve("quest_npc.yml"), original);
        Files.writeString(directory.resolve("filip_npc.yml"), original);
        List<String> replies = new ArrayList<>();

        quests.spawnAt(new Location(world, 20, 70, 30), replies::add);
        storage.spawnAt(new Location(world, 20, 70, 30), replies::add);

        assertEquals(original, Files.readString(directory.resolve("quest_npc.yml")));
        assertEquals(original, Files.readString(directory.resolve("filip_npc.yml")));
        verify(previous, never()).remove();
        assertEquals(2, replies.size());
        assertTrue(replies.stream().allMatch(reply -> reply.contains("anulowane")));
    }

    @Test void closingEachNpcMenuRunsAfterTheClickEvent() throws Exception {
        for (boolean contract : new boolean[]{true, false}) {
            Player player = player();
            InventoryView view = view(menu(contract, player.getUniqueId()));
            when(player.getOpenInventory()).thenReturn(view);
            InventoryClickEvent event = click(player, view, contract ? 49 : 53);

            if (contract) quests.onContractClick(event); else storage.onClick(event);

            verify(event).setCancelled(true);
            verify(player, never()).closeInventory();
            assertEquals(1, tasks.size());
            tasks.remove().run();
            verify(player).closeInventory();
        }
    }

    @Test void delayedClicksCannotCloseAnotherWindowOpenedByThePlayer() throws Exception {
        for (boolean contract : new boolean[]{true, false}) {
            Player player = player();
            InventoryView oldView = view(menu(contract, player.getUniqueId()));
            when(player.getOpenInventory()).thenReturn(oldView);
            InventoryClickEvent event = click(player, oldView, contract ? 49 : 53);
            if (contract) quests.onContractClick(event); else storage.onClick(event);
            InventoryView replacement = view(null);
            when(player.getOpenInventory()).thenReturn(replacement);

            assertEquals(1, tasks.size());
            tasks.remove().run();

            verify(player, never()).closeInventory();
        }
    }

    private static Player player() {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.isOnline()).thenReturn(true);
        PlayerInventory inventory = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inventory);
        return player;
    }

    private static InventoryView view(InventoryHolder holder) {
        Inventory inventory = mock(Inventory.class);
        when(inventory.getHolder()).thenReturn(holder);
        InventoryView view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(inventory);
        return view;
    }

    private static InventoryClickEvent click(Player player, InventoryView view, int slot) {
        InventoryClickEvent event = mock(InventoryClickEvent.class);
        when(event.getView()).thenReturn(view);
        when(event.getWhoClicked()).thenReturn(player);
        when(event.getRawSlot()).thenReturn(slot);
        when(event.getClick()).thenReturn(ClickType.LEFT);
        return event;
    }

    private static InventoryHolder menu(boolean contract, UUID player) throws Exception {
        Class<?> type = Class.forName(contract ? "pl.dailyquests.QuestNpcSystem$ContractMenu"
                : "pl.dailyquests.FilipNpcSystem$StorageMenu");
        var constructor = type.getDeclaredConstructor(UUID.class, contract ? String.class : int.class, List.class);
        constructor.setAccessible(true);
        return (InventoryHolder) constructor.newInstance(player, contract ? "2026-12-13" : 0, List.of());
    }
}
