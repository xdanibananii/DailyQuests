package pl.dailyquests;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import java.lang.reflect.*;
import java.nio.file.Path;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GerwantBookGuaranteeTest {
    private static final String DAY = "2026-12-13";
    private static final List<String> COMMON_IDS = List.of("zombie_horde", "skeleton_patrol", "spider_nest");
    @TempDir Path temp;
    private Connection db;
    private DailyQuestsPlugin plugin;
    private CrateSystem crates;
    private GerwantNpcSystem gerwant;
    private MockedStatic<Bukkit> bukkit;

    private record ContractView(int slot, String id, int amount, int xp, int stars, int progress, boolean claimed,
                                GerwantNpcSystem.BookReward book) { }

    @BeforeEach void setup() throws Exception {
        db = DriverManager.getConnection("jdbc:sqlite:" + temp.resolve("gerwant.db"));
        plugin = mock(DailyQuestsPlugin.class);
        when(plugin.namespace()).thenReturn("dailyquests");
        when(plugin.getDataFolder()).thenReturn(temp.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("gerwant-books-test"));
        when(plugin.database()).thenReturn(db);
        when(plugin.questDay()).thenReturn(DAY);
        crates = mock(CrateSystem.class);
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
        gerwant = new GerwantNpcSystem(plugin, crates);
        execute("CREATE TABLE dq_wallet(uuid TEXT PRIMARY KEY,stars INTEGER NOT NULL)");
    }

    @AfterEach void close() throws SQLException { bukkit.close(); db.close(); }

    @Test void existingDeterministicAmountsXpAndRandomBooksMatchThePreviousVersion() throws Exception {
        UUID uuid = UUID.fromString("11111111-2222-3333-4444-555555555555");
        // Frozen results from the generator in commit 00983a2, before the guarantee was added.
        String fixtures = """
                2026-12-13,zombie_horde,23,402,none
                2026-12-13,creeper_problem,8,245,none
                2026-12-13,enderman_hunt,4,206,none
                2026-12-13,vindicator_job,4,244,unbreaking:3
                2026-12-13,ravager_contract,4,408,sharpness:4
                2026-12-14,zombie_horde,21,599,none
                2026-12-14,creeper_problem,14,567,sharpness:1
                2026-12-14,enderman_hunt,5,203,none
                2026-12-14,vindicator_job,8,504,looting:3
                2026-12-14,ravager_contract,3,413,unbreaking:3
                2027-01-01,zombie_horde,25,497,sharpness:1
                2027-01-01,creeper_problem,14,489,none
                2027-01-01,enderman_hunt,8,511,none
                2027-01-01,vindicator_job,4,268,none
                2027-01-01,ravager_contract,2,251,efficiency:4
                """;
        for (String line : fixtures.lines().toList()) {
            String[] columns = line.split(",");
            ContractView generated = natural(uuid, columns[0], 0, columns[1]);
            assertEquals(Integer.parseInt(columns[2]), generated.amount(), line);
            assertEquals(Integer.parseInt(columns[3]), generated.xp(), line);
            GerwantNpcSystem.BookReward expected = null;
            if (!columns[4].equals("none")) {
                String[] book = columns[4].split(":");
                expected = new GerwantNpcSystem.BookReward(book[0], Integer.parseInt(book[1]), 1);
            }
            assertEquals(expected, generated.book(), line);
        }
    }

    @Test void newDailySetsHaveABookAcrossPlayersDaysAndDimensionSettings() throws Exception {
        int guaranteedSets = 0, naturallyRewardedSets = 0;
        for (boolean nether : new boolean[] {false, true}) {
            when(plugin.isDimensionEnabled("NETHER")).thenReturn(nether);
            for (int person = 0; person < 16; person++) {
                UUID uuid = new UUID(nether ? 1 : 0, person + 1);
                for (int offset = 0; offset < 16; offset++) {
                    String day = LocalDate.of(2026, 11, 1).plusDays(offset).toString();
                    List<ContractView> contracts = contracts(uuid, day);
                    assertEquals(3, contracts.size());
                    assertTrue(contracts.stream().anyMatch(contract -> contract.book() != null), uuid + " " + day);
                    long naturalBooks = 0;
                    for (ContractView current : contracts) {
                        ContractView natural = natural(uuid, day, current.slot(), current.id());
                        assertEquals(natural.amount(), current.amount());
                        assertEquals(natural.xp(), current.xp());
                        assertEquals(natural.stars(), current.stars());
                        assertFalse(current.claimed());
                        assertEquals(0, current.progress());
                        if (natural.book() != null) {
                            naturalBooks++;
                            assertEquals(natural.book(), current.book());
                        }
                        if (!nether) assertFalse(isNether(current.id()));
                    }
                    long actualBooks = contracts.stream().filter(contract -> contract.book() != null).count();
                    assertEquals(Math.max(1, naturalBooks), actualBooks);
                    assertEquals(naturalBooks == 0 ? 1 : 0, guaranteeCount(uuid, day));
                    if (naturalBooks == 0) guaranteedSets++; else naturallyRewardedSets++;
                    assertEquals(contracts, contracts(uuid, day), "Reopening must not reroll a reward");
                }
            }
        }
        assertTrue(guaranteedSets > 0);
        assertTrue(naturallyRewardedSets > 0);
    }

    @Test void existingTodayGetsOneBookWithoutChangingProgressClaimsOrAssignments() throws Exception {
        UUID uuid = playerWithoutBooks(COMMON_IDS);
        seed(uuid, COMMON_IDS, Set.of(0));
        execute("UPDATE gerwant_contracts SET progress=3 WHERE uuid='" + uuid + "' AND day='" + DAY + "' AND slot=2");
        List<String> before = contractRows(uuid, DAY);
        List<ContractView> assigned = contracts(uuid, DAY);
        assertEquals(before, contractRows(uuid, DAY));
        assertNull(assigned.get(0).book(), "An already claimed old contract is not retroactively rewarded");
        assertNotNull(assigned.get(1).book());
        assertNull(assigned.get(2).book());
        assertTrue(assigned.get(0).claimed());
        assertEquals(3, assigned.get(2).progress());
        assertEquals(1, guaranteeCount(uuid, DAY));
        assertEquals(assigned, contracts(uuid, DAY));
    }

    @Test void guaranteedBookSurvivesActualDatabaseCloseAndPluginRecreation() throws Exception {
        UUID uuid = playerWithoutBooks(COMMON_IDS);
        seed(uuid, COMMON_IDS, Set.of());
        List<ContractView> before = contracts(uuid, DAY);
        List<String> savedRows = contractRows(uuid, DAY);
        restart();
        assertEquals(before, contracts(uuid, DAY));
        assertEquals(savedRows, contractRows(uuid, DAY));
        assertEquals(1, guaranteeCount(uuid, DAY));
    }

    @Test void claimingTheGuaranteedContractDoesNotCreateAnotherBookOrAllowRepeatClaim() throws Exception {
        UUID uuid = playerWithoutBooks(COMMON_IDS);
        seed(uuid, COMMON_IDS, Set.of());
        List<ContractView> before = contracts(uuid, DAY);
        ContractView selected = before.stream().filter(contract -> contract.book() != null).findFirst().orElseThrow();
        AtomicReference<GerwantNpcSystem.BookReward> received = new AtomicReference<>();
        assertTrue(GerwantRewardStore.claim(db, plugin.getLogger(), uuid, DAY, selected.slot(), selected.id(),
                selected.amount(), selected.stars(), () -> received.set(selected.book()), () -> received.set(null)));
        assertEquals(selected.book(), received.get());
        assertFalse(GerwantRewardStore.claim(db, plugin.getLogger(), uuid, DAY, selected.slot(), selected.id(),
                selected.amount(), selected.stars(), () -> fail("Already claimed"), () -> {}));
        restart();
        List<ContractView> after = contracts(uuid, DAY);
        assertEquals(before.stream().map(ContractView::book).toList(), after.stream().map(ContractView::book).toList());
        assertTrue(after.get(selected.slot()).claimed());
        assertEquals(1, guaranteeCount(uuid, DAY));
        assertEquals(selected.stars(), scalar("SELECT stars FROM dq_wallet"));
    }

    @Test void unavailableNetherBookDoesNotReplaceAnAvailableBookGuarantee() throws Exception {
        List<String> ids = List.of("blaze_contract", "zombie_horde", "skeleton_patrol");
        UUID uuid = playerMatching(ids, natural -> natural.get(0).book() != null
                && natural.get(1).book() == null && natural.get(2).book() == null);
        seed(uuid, ids, Set.of());
        List<ContractView> disabled = contracts(uuid, DAY);
        assertEquals(natural(uuid, DAY, 0, ids.get(0)).book(), disabled.get(0).book());
        assertNotNull(disabled.get(1).book());
        assertNull(disabled.get(2).book());
        assertEquals(1, guaranteeCount(uuid, DAY));
        when(plugin.isDimensionEnabled("NETHER")).thenReturn(true);
        assertEquals(disabled, contracts(uuid, DAY));
        when(plugin.isDimensionEnabled("NETHER")).thenReturn(false);
        restart();
        assertEquals(disabled, contracts(uuid, DAY));
    }

    @Test void bookAlreadyEarnedInNetherDoesNotGenerateAnotherAfterNetherIsDisabled() throws Exception {
        List<String> ids = List.of("blaze_contract", "zombie_horde", "skeleton_patrol");
        UUID uuid = playerMatching(ids, natural -> natural.get(0).book() != null
                && natural.get(1).book() == null && natural.get(2).book() == null);
        seed(uuid, ids, Set.of(0));
        List<ContractView> contracts = contracts(uuid, DAY);
        assertNotNull(contracts.get(0).book());
        assertNull(contracts.get(1).book());
        assertNull(contracts.get(2).book());
        assertEquals(0, guaranteeCount(uuid, DAY));
        assertTrue(contracts.get(0).claimed());
    }

    @Test void fallbackPrefersOverworldAndKeepsItsBookWhenNetherIsDisabled() throws Exception {
        List<String> ids = List.of("blaze_contract", "zombie_horde", "skeleton_patrol");
        UUID uuid = playerWithoutBooks(ids);
        when(plugin.isDimensionEnabled("NETHER")).thenReturn(true);
        seed(uuid, ids, Set.of());
        List<ContractView> before = contracts(uuid, DAY);
        assertNull(before.get(0).book());
        assertNotNull(before.get(1).book());
        assertNull(before.get(2).book());
        when(plugin.isDimensionEnabled("NETHER")).thenReturn(false);
        assertEquals(before, contracts(uuid, DAY));
        assertEquals(1, guaranteeCount(uuid, DAY));
    }

    @Test void alreadyClosedOldSetIsNotReopenedAndNextDayHasItsBook() throws Exception {
        UUID uuid = playerWithoutBooks(COMMON_IDS);
        seed(uuid, COMMON_IDS, Set.of(0, 1, 2));
        List<String> before = contractRows(uuid, DAY);
        List<ContractView> closed = contracts(uuid, DAY);
        assertTrue(closed.stream().allMatch(ContractView::claimed));
        assertTrue(closed.stream().allMatch(contract -> contract.book() == null));
        assertEquals(0, guaranteeCount(uuid, DAY));
        assertEquals(before, contractRows(uuid, DAY));
        List<ContractView> tomorrow = contracts(uuid, "2026-12-14");
        assertTrue(tomorrow.stream().anyMatch(contract -> contract.book() != null));
        assertTrue(tomorrow.stream().noneMatch(ContractView::claimed));
        assertEquals(before, contractRows(uuid, DAY));
    }

    @Test void failedGuaranteeWriteDoesNotInventARewardOrModifyExistingContractState() throws Exception {
        UUID uuid = playerWithoutBooks(COMMON_IDS);
        seed(uuid, COMMON_IDS, Set.of());
        List<String> before = contractRows(uuid, DAY);
        execute("CREATE TRIGGER reject_book BEFORE INSERT ON gerwant_guaranteed_books BEGIN SELECT RAISE(FAIL,'write failed'); END");
        assertTrue(contracts(uuid, DAY).isEmpty());
        assertEquals(0, guaranteeCount(uuid, DAY));
        assertEquals(before, contractRows(uuid, DAY));
        execute("DROP TRIGGER reject_book");
        assertTrue(contracts(uuid, DAY).stream().anyMatch(contract -> contract.book() != null));
        assertEquals(1, guaranteeCount(uuid, DAY));
        assertEquals(before, contractRows(uuid, DAY));
    }

    @Test void actualMenuAndClaimUseTheSameSavedBookAndASecondClickCannotPayAgain() throws Exception {
        UUID uuid = playerWithoutBooks(COMMON_IDS);
        seed(uuid, COMMON_IDS, Set.of());
        List<ContractView> assigned = contracts(uuid, DAY);
        ContractView selected = assigned.stream().filter(contract -> contract.book() != null).findFirst().orElseThrow();
        restart();
        Player player = player(uuid);
        PlayerInventory playerInventory = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(playerInventory);
        when(playerInventory.getStorageContents()).thenReturn(new ItemStack[36]);
        when(playerInventory.addItem(any(ItemStack.class))).thenReturn(new HashMap<>());
        Inventory simulation = mock(Inventory.class);
        when(simulation.addItem(any(ItemStack.class))).thenReturn(new HashMap<>());
        bukkit.when(() -> Bukkit.createInventory(null, 36)).thenReturn(simulation);
        List<Inventory> shown = new ArrayList<>();
        Map<Inventory, ItemStack[]> displayed = new IdentityHashMap<>();
        bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), eq(27), anyString())).thenAnswer(call -> {
            InventoryHolder holder = call.getArgument(0);
            Inventory inventory = mock(Inventory.class);
            when(inventory.getHolder()).thenReturn(holder);
            ItemStack[] slots = new ItemStack[27];
            doAnswer(set -> { slots[set.getArgument(0)] = set.getArgument(1); return null; })
                    .when(inventory).setItem(anyInt(), any(ItemStack.class));
            shown.add(inventory); displayed.put(inventory, slots);
            return inventory;
        });
        ItemStack book = mock(ItemStack.class); when(book.clone()).thenReturn(book);
        gerwant = spy(gerwant);
        AtomicReference<GerwantNpcSystem.BookReward> deliveredBook = new AtomicReference<>();
        doAnswer(call -> { deliveredBook.set(call.getArgument(0)); return book; }).when(gerwant).enchantedBook(any());
        try (var registry = PaperRegistryFixture.open(); MockedConstruction<ItemStack> items = mockConstruction(ItemStack.class, (stack, context) -> {
            ItemMeta meta = mock(ItemMeta.class);
            AtomicReference<List<String>> lore = new AtomicReference<>(List.of());
            doAnswer(call -> { lore.set(call.getArgument(0)); return null; }).when(meta).setLore(anyList());
            when(meta.getLore()).thenAnswer(call -> lore.get());
            when(stack.getItemMeta()).thenReturn(meta);
        })) {
            Method open = GerwantNpcSystem.class.getDeclaredMethod("open", Player.class); open.setAccessible(true);
            open.invoke(gerwant, player);
            Inventory menu = shown.getFirst();
            ItemStack information = displayed.get(menu)[new int[] {10, 13, 16}[selected.slot()]];
            assertTrue(information.getItemMeta().getLore().stream().map(ChatColor::stripColor)
                    .anyMatch(line -> line.startsWith("Księga: ")));
            @SuppressWarnings("unchecked") Map<Integer, GerwantNpcSystem.BookReward> menuBooks =
                    (Map<Integer, GerwantNpcSystem.BookReward>) field(menu.getHolder(), "books");
            assertEquals(selected.book(), menuBooks.get(selected.slot()));
            InventoryView view = mock(InventoryView.class); when(view.getTopInventory()).thenReturn(menu);
            InventoryClickEvent event = mock(InventoryClickEvent.class);
            when(event.getView()).thenReturn(view); when(event.getWhoClicked()).thenReturn(player);
            when(event.getRawSlot()).thenReturn(new int[] {19, 22, 25}[selected.slot()]);
            gerwant.onInventoryClick(event);
            gerwant.onInventoryClick(event);
            assertEquals(selected.book(), deliveredBook.get());
            verify(playerInventory, times(1)).addItem(book);
            verify(player, times(1)).giveExp(selected.xp());
            assertEquals(selected.stars(), scalar("SELECT stars FROM dq_wallet"));
            assertTrue(contracts(uuid, DAY).get(selected.slot()).claimed());
            assertEquals(1, guaranteeCount(uuid, DAY));
        }
    }

    private List<ContractView> contracts(UUID player, String day) throws Exception {
        Method method = GerwantNpcSystem.class.getDeclaredMethod("getContracts", Player.class, String.class);
        method.setAccessible(true);
        List<?> values = (List<?>) method.invoke(gerwant, player(player), day);
        List<ContractView> result = new ArrayList<>();
        for (Object value : values) result.add(view(value));
        return result;
    }

    private ContractView natural(UUID player, String day, int slot, String id) throws Exception {
        Method templateMethod = GerwantNpcSystem.class.getDeclaredMethod("template", String.class);
        templateMethod.setAccessible(true);
        Object template = templateMethod.invoke(gerwant, id);
        Class<?> contractType = Class.forName(GerwantNpcSystem.class.getName() + "$Contract");
        Constructor<?> constructor = contractType.getDeclaredConstructor(template.getClass(), int.class, UUID.class, String.class);
        constructor.setAccessible(true);
        return view(constructor.newInstance(template, slot, player, day));
    }

    private static ContractView view(Object contract) throws Exception {
        Object template = field(contract, "template");
        return new ContractView((int) field(contract, "slot"), (String) field(template, "id"),
                (int) field(contract, "amount"), (int) field(contract, "xp"), (int) field(template, "stars"),
                (int) field(contract, "progress"), (boolean) field(contract, "claimed"),
                (GerwantNpcSystem.BookReward) field(contract, "bookReward"));
    }

    private UUID playerWithoutBooks(List<String> ids) throws Exception {
        return playerMatching(ids, natural -> natural.stream().allMatch(contract -> contract.book() == null));
    }

    private UUID playerMatching(List<String> ids, java.util.function.Predicate<List<ContractView>> condition) throws Exception {
        for (int candidate = 1; candidate <= 10000; candidate++) {
            UUID uuid = new UUID(0x47455257414e54L, candidate);
            List<ContractView> natural = new ArrayList<>();
            for (int slot = 0; slot < ids.size(); slot++) natural.add(natural(uuid, DAY, slot, ids.get(slot)));
            if (condition.test(natural)) return uuid;
        }
        throw new AssertionError("No deterministic fixture matched the required reward pattern");
    }

    private void seed(UUID uuid, List<String> ids, Set<Integer> claimed) throws Exception {
        try (PreparedStatement insert = db.prepareStatement("INSERT INTO gerwant_contracts(uuid,day,slot,contract_id,progress,claimed) VALUES(?,?,?,?,?,?)")) {
            for (int slot = 0; slot < ids.size(); slot++) {
                ContractView natural = natural(uuid, DAY, slot, ids.get(slot));
                insert.setString(1, uuid.toString()); insert.setString(2, DAY); insert.setInt(3, slot);
                insert.setString(4, ids.get(slot)); insert.setInt(5, natural.amount()); insert.setInt(6, claimed.contains(slot) ? 1 : 0);
                insert.executeUpdate();
            }
        }
    }

    private List<String> contractRows(UUID uuid, String day) throws SQLException {
        try (PreparedStatement query = db.prepareStatement("SELECT uuid,day,slot,contract_id,progress,claimed FROM gerwant_contracts WHERE uuid=? AND day=? ORDER BY slot")) {
            query.setString(1, uuid.toString()); query.setString(2, day);
            try (ResultSet rows = query.executeQuery()) {
                List<String> result = new ArrayList<>();
                while (rows.next()) result.add(rows.getString(1) + ":" + rows.getString(2) + ":" + rows.getInt(3)
                        + ":" + rows.getString(4) + ":" + rows.getInt(5) + ":" + rows.getInt(6));
                return result;
            }
        }
    }

    private int guaranteeCount(UUID uuid, String day) throws SQLException {
        try (PreparedStatement query = db.prepareStatement("SELECT COUNT(*) FROM gerwant_guaranteed_books WHERE uuid=? AND day=?")) {
            query.setString(1, uuid.toString()); query.setString(2, day);
            try (ResultSet rows = query.executeQuery()) { assertTrue(rows.next()); return rows.getInt(1); }
        }
    }

    private void restart() throws SQLException {
        db.close();
        db = DriverManager.getConnection("jdbc:sqlite:" + temp.resolve("gerwant.db"));
        when(plugin.database()).thenReturn(db);
        gerwant = new GerwantNpcSystem(plugin, crates);
    }

    private Player player(UUID uuid) { Player player = mock(Player.class); when(player.getUniqueId()).thenReturn(uuid); return player; }
    private static boolean isNether(String id) { return Set.of("blaze_contract", "piglin_patrol", "hoglin_hunt").contains(id); }
    private static Object field(Object value, String name) throws Exception { Field field = value.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(value); }
    private void execute(String sql) throws SQLException { try (Statement statement = db.createStatement()) { statement.executeUpdate(sql); } }
    private int scalar(String sql) throws SQLException {
        try (Statement statement = db.createStatement(); ResultSet result = statement.executeQuery(sql)) { assertTrue(result.next()); return result.getInt(1); }
    }
}
