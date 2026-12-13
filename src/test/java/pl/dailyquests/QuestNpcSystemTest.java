package pl.dailyquests;

import org.bukkit.Material;
import org.bukkit.block.Container;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

class QuestNpcSystemTest {
    private static final UUID PLAYER = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final String DAY = "2026-12-13";
    private Connection db;

    @BeforeEach void connect() throws SQLException { db = DriverManager.getConnection("jdbc:sqlite::memory:"); }
    @AfterEach void close() throws SQLException { db.close(); }

    @Test void legacyMigrationRetainsClaimAndHistoryAcrossRerolls() throws SQLException {
        execute("CREATE TABLE npc_contracts(uuid TEXT,day TEXT,quest_id TEXT,claimed INTEGER,PRIMARY KEY(uuid,day))");
        execute("INSERT INTO npc_contracts VALUES('" + PLAYER + "','" + DAY + "','old_contract',1)");

        QuestNpcSystem.initializeSchema(db);

        assertEquals(1, scalar("SELECT claimed FROM npc_contracts WHERE slot=0"));
        assertEquals(1, scalar("SELECT COUNT(*) FROM npc_contract_history WHERE quest_id='old_contract'"));
        execute("UPDATE npc_contracts SET quest_id='replacement',claimed=0 WHERE slot=0");
        assertEquals(2, scalar("SELECT COUNT(*) FROM npc_contract_history"));
        assertTrue(db.getAutoCommit());
    }

    @Test void failedMigrationRollsBackOriginalTableAndRows() throws SQLException {
        execute("CREATE TABLE npc_contracts(uuid TEXT,day TEXT,quest_id TEXT,claimed INTEGER,PRIMARY KEY(uuid,day))");
        execute("INSERT INTO npc_contracts VALUES('" + PLAYER + "','" + DAY + "','valuable_contract',1)");
        // Force a failure after the old table has been copied and dropped inside the transaction.
        execute("CREATE TABLE npc_contract_history(uuid TEXT,day TEXT,quest_id TEXT,required_extra TEXT NOT NULL)");

        assertThrows(SQLException.class, () -> QuestNpcSystem.initializeSchema(db));

        assertEquals(1, scalar("SELECT claimed FROM npc_contracts WHERE quest_id='valuable_contract'"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM pragma_table_info('npc_contracts') WHERE name='slot'"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM sqlite_master WHERE name='npc_contracts_legacy'"));
        assertTrue(db.getAutoCommit());
    }

    @Test void deliveryCommitsClaimAndStarsOnlyOnce() throws SQLException {
        prepareDelivery();
        AtomicInteger removed = new AtomicInteger(), restored = new AtomicInteger();

        assertTrue(deliver("contract", removed::incrementAndGet, restored::incrementAndGet));
        assertFalse(deliver("contract", removed::incrementAndGet, restored::incrementAndGet));

        assertEquals(1, scalar("SELECT claimed FROM npc_contracts"));
        assertEquals(7, scalar("SELECT stars FROM dq_wallet"));
        assertEquals(1, removed.get());
        assertEquals(0, restored.get());
        assertTrue(db.getAutoCommit());
    }

    @Test void oldPanelCannotClaimAnotherContractInTheSameSlot() throws SQLException {
        prepareDelivery();
        execute("UPDATE npc_contracts SET quest_id='replacement'");
        AtomicInteger removed = new AtomicInteger();

        assertFalse(deliver("contract", removed::incrementAndGet, () -> fail("Nothing was removed")));

        assertEquals(0, scalar("SELECT claimed FROM npc_contracts"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM dq_wallet"));
        assertEquals(0, removed.get());
    }

    @Test void rewardWriteFailureDoesNotConsumeItemsOrClaim() throws SQLException {
        prepareDelivery();
        execute("CREATE TRIGGER reject_reward BEFORE INSERT ON dq_wallet BEGIN SELECT RAISE(FAIL,'wallet unavailable'); END");
        AtomicInteger removed = new AtomicInteger();

        assertThrows(SQLException.class, () -> deliver("contract", removed::incrementAndGet, () -> fail("Inventory unchanged")));

        assertEquals(0, scalar("SELECT claimed FROM npc_contracts"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM dq_wallet"));
        assertEquals(0, removed.get());
        assertTrue(db.getAutoCommit());
    }

    @Test void inventoryFailureRestoresExactItemsAndRollsBackReward() throws SQLException {
        prepareDelivery();
        ItemMeta originalMeta = mock(ItemMeta.class);
        ItemStack original = stack(Material.TRIDENT, 1, originalMeta);
        ItemStack[] before = {original, null};
        AtomicReference<ItemStack[]> inventory = new AtomicReference<>(before);

        assertThrows(IllegalStateException.class, () -> deliver("contract", () -> {
            inventory.set(new ItemStack[2]);
            throw new IllegalStateException("Inventory mutation failed");
        }, () -> inventory.set(before)));

        assertSame(before, inventory.get());
        assertSame(originalMeta, inventory.get()[0].getItemMeta());
        assertEquals(0, scalar("SELECT claimed FROM npc_contracts"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM dq_wallet"));
        assertTrue(db.getAutoCommit());
    }

    @Test void commitFailureRestoresItemsAndRollsBackClaimAndStars() throws SQLException {
        prepareDelivery();
        execute("PRAGMA foreign_keys=ON");
        execute("DROP TABLE dq_wallet");
        execute("CREATE TABLE wallet_owners(uuid TEXT PRIMARY KEY)");
        execute("CREATE TABLE dq_wallet(uuid TEXT PRIMARY KEY,stars INTEGER NOT NULL,"
                + "FOREIGN KEY(uuid) REFERENCES wallet_owners(uuid) DEFERRABLE INITIALLY DEFERRED)");
        AtomicInteger removed = new AtomicInteger(), restored = new AtomicInteger();

        assertThrows(SQLException.class, () -> deliver("contract", removed::incrementAndGet, restored::incrementAndGet));

        assertEquals(1, removed.get(), "The deferred SQL constraint fails only at commit, after removal");
        assertEquals(1, restored.get());
        assertEquals(0, scalar("SELECT claimed FROM npc_contracts"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM dq_wallet"));
        assertTrue(db.getAutoCommit());
    }

    @Test void deliveryRefusesAnotherOpenTransaction() throws SQLException {
        prepareDelivery();
        db.setAutoCommit(false);
        assertThrows(SQLException.class, () -> deliver("contract", () -> fail("No removal"), () -> {}));
        assertFalse(db.getAutoCommit(), "A different transaction must not be committed by this operation");
        db.rollback();
        db.setAutoCommit(true);
    }

    @Test void connectionCleanupFailureDoesNotTurnACommittedDeliveryIntoFailure() throws SQLException {
        prepareDelivery();
        Connection failingCleanup = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{Connection.class}, (proxy, method, args) -> {
                    if (method.getName().equals("setAutoCommit") && Boolean.TRUE.equals(args[0]))
                        throw new SQLException("Connection mode unavailable");
                    try { return method.invoke(db, args); }
                    catch (InvocationTargetException ex) { throw ex.getCause(); }
                });
        AtomicInteger removed = new AtomicInteger(), restored = new AtomicInteger();

        assertTrue(QuestNpcSystem.completeDelivery(failingCleanup, PLAYER, DAY, 0, "contract", 7,
                removed::incrementAndGet, restored::incrementAndGet));

        assertEquals(1, removed.get());
        assertEquals(0, restored.get());
        assertEquals(1, scalar("SELECT claimed FROM npc_contracts"));
        assertEquals(7, scalar("SELECT stars FROM dq_wallet"));
        db.setAutoCommit(true);
    }

    @Test void failedRollbackCannotCommitAClaimWithoutItsReward() throws SQLException {
        prepareDelivery();
        execute("CREATE TRIGGER reject_reward BEFORE INSERT ON dq_wallet BEGIN SELECT RAISE(FAIL,'wallet unavailable'); END");
        Connection failing = spy(db);
        doThrow(new SQLException("Rollback failed")).when(failing).rollback();

        assertThrows(SQLException.class, () -> QuestNpcSystem.completeDelivery(failing, PLAYER, DAY, 0,
                "contract", 7, () -> fail("No inventory mutation"), () -> {}));

        verify(failing, never()).setAutoCommit(true);
        assertFalse(db.getAutoCommit());
        db.rollback();
        db.setAutoCommit(true);
        assertEquals(0, scalar("SELECT claimed FROM npc_contracts"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM dq_wallet"));
    }

    @Test void failedMigrationRollbackCannotCommitHalfOfTheSchema() throws SQLException {
        execute("CREATE TABLE npc_contracts(uuid TEXT,day TEXT,quest_id TEXT,claimed INTEGER,PRIMARY KEY(uuid,day))");
        execute("INSERT INTO npc_contracts VALUES('" + PLAYER + "','" + DAY + "','valuable_contract',1)");
        execute("CREATE TABLE npc_contract_history(uuid TEXT,day TEXT,quest_id TEXT,required_extra TEXT NOT NULL)");
        Connection failing = spy(db);
        doThrow(new SQLException("Rollback failed")).when(failing).rollback();

        assertThrows(SQLException.class, () -> QuestNpcSystem.initializeSchema(failing));

        verify(failing, never()).setAutoCommit(true);
        assertFalse(db.getAutoCommit());
        db.rollback();
        db.setAutoCommit(true);
        assertEquals(0, scalar("SELECT COUNT(*) FROM pragma_table_info('npc_contracts') WHERE name='slot'"));
        assertEquals(1, scalar("SELECT claimed FROM npc_contracts WHERE quest_id='valuable_contract'"));
    }

    @Test void rerollCommitsNewContractHistoryAndPaymentOnlyOnce() throws SQLException {
        prepareDelivery();
        AtomicInteger payments = new AtomicInteger();

        assertTrue(QuestNpcSystem.completeReroll(db, PLAYER, DAY, 0, "contract", "replacement",
                payments::incrementAndGet, () -> fail("No rollback")));
        assertFalse(QuestNpcSystem.completeReroll(db, PLAYER, DAY, 0, "contract", "another",
                payments::incrementAndGet, () -> fail("No mutation")));

        assertEquals(1, payments.get());
        assertEquals(1, scalar("SELECT COUNT(*) FROM npc_contracts WHERE quest_id='replacement' AND claimed=0"));
        assertEquals(2, scalar("SELECT COUNT(*) FROM npc_contract_history"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM npc_contract_history WHERE quest_id='another'"));
        assertTrue(db.getAutoCommit());
    }

    @Test void failedRerollPaymentRestoresLevelsAndThePreviousContractAndHistory() throws SQLException {
        prepareDelivery();
        AtomicInteger levels = new AtomicInteger(20);

        assertThrows(IllegalStateException.class, () -> QuestNpcSystem.completeReroll(db, PLAYER, DAY, 0,
                "contract", "replacement", () -> {
                    levels.set(10);
                    throw new IllegalStateException("Experience update failed");
                }, () -> levels.set(20)));

        assertEquals(20, levels.get());
        assertEquals(1, scalar("SELECT COUNT(*) FROM npc_contracts WHERE quest_id='contract' AND claimed=0"));
        assertEquals(1, scalar("SELECT COUNT(*) FROM npc_contract_history"));
        assertTrue(db.getAutoCommit());
    }

    @Test void rerollCommitFailureRestoresPaymentAndKeepsTheOriginalAssignment() throws SQLException {
        prepareDelivery();
        execute("PRAGMA foreign_keys=ON");
        execute("CREATE TABLE parent(id INTEGER PRIMARY KEY)");
        execute("CREATE TABLE guard(parent_id INTEGER REFERENCES parent(id) DEFERRABLE INITIALLY DEFERRED)");
        execute("CREATE TRIGGER reject_reroll AFTER UPDATE ON npc_contracts BEGIN INSERT INTO guard VALUES(42); END");
        AtomicInteger levels = new AtomicInteger(20);

        assertThrows(SQLException.class, () -> QuestNpcSystem.completeReroll(db, PLAYER, DAY, 0,
                "contract", "replacement", () -> levels.set(10), () -> levels.set(20)));

        assertEquals(20, levels.get());
        assertEquals(1, scalar("SELECT COUNT(*) FROM npc_contracts WHERE quest_id='contract'"));
        assertEquals(1, scalar("SELECT COUNT(*) FROM npc_contract_history"));
        assertTrue(db.getAutoCommit());
    }

    @Test void fullShulkerAndBundleAreNotDeliverable() {
        Inventory contents = mock(Inventory.class);
        Container container = mock(Container.class);
        when(container.getInventory()).thenReturn(contents);
        BlockStateMeta boxMeta = mock(BlockStateMeta.class);
        when(boxMeta.getBlockState()).thenReturn(container);
        ItemStack box = stack(Material.SHULKER_BOX, 1, boxMeta);
        when(contents.isEmpty()).thenReturn(false);
        assertFalse(QuestNpcSystem.isDeliverable(box, Material.SHULKER_BOX));
        when(contents.isEmpty()).thenReturn(true);
        assertTrue(QuestNpcSystem.isDeliverable(box, Material.SHULKER_BOX));

        BundleMeta bundleMeta = mock(BundleMeta.class);
        ItemStack bundle = stack(Material.BUNDLE, 1, bundleMeta);
        when(bundleMeta.hasItems()).thenReturn(true);
        assertFalse(QuestNpcSystem.isDeliverable(bundle, Material.BUNDLE));
        when(bundleMeta.hasItems()).thenReturn(false);
        assertTrue(QuestNpcSystem.isDeliverable(bundle, Material.BUNDLE));
    }

    @Test void partialDeliveryKeepsOriginalSnapshotAndOtherSlots() {
        ItemMeta namedMeta = mock(ItemMeta.class);
        ItemStack[] original = {stack(Material.IRON_INGOT, 32, namedMeta), stack(Material.DIAMOND, 3, null), null};

        ItemStack[] remaining = QuestNpcSystem.removeDelivery(original, Material.IRON_INGOT, 10);

        assertNotNull(remaining);
        assertNotSame(original[0], remaining[0]);
        assertEquals(32, original[0].getAmount());
        assertEquals(22, remaining[0].getAmount());
        assertSame(namedMeta, remaining[0].getItemMeta());
        assertEquals(3, remaining[1].getAmount());
        assertNull(remaining[2]);
        assertNull(QuestNpcSystem.removeDelivery(original, Material.IRON_INGOT, 33));
        assertEquals(32, original[0].getAmount());
    }

    private static ItemStack stack(Material material, int amount, ItemMeta meta) {
        ItemStack stack = mock(ItemStack.class);
        AtomicInteger count = new AtomicInteger(amount);
        when(stack.getType()).thenReturn(material);
        when(stack.getAmount()).thenAnswer(invocation -> count.get());
        doAnswer(invocation -> { count.set(invocation.getArgument(0)); return null; }).when(stack).setAmount(anyInt());
        when(stack.getItemMeta()).thenReturn(meta);
        when(stack.clone()).thenAnswer(invocation -> stack(material, count.get(), meta));
        return stack;
    }

    private void prepareDelivery() throws SQLException {
        QuestNpcSystem.initializeSchema(db);
        execute("CREATE TABLE dq_wallet(uuid TEXT PRIMARY KEY,stars INTEGER NOT NULL)");
        execute("INSERT INTO npc_contracts VALUES('" + PLAYER + "','" + DAY + "',0,'contract',0)");
    }

    private boolean deliver(String expectedId, Runnable remove, Runnable restore) throws SQLException {
        return QuestNpcSystem.completeDelivery(db, PLAYER, DAY, 0, expectedId, 7, remove, restore);
    }

    private void execute(String sql) throws SQLException {
        try (Statement statement = db.createStatement()) { statement.executeUpdate(sql); }
    }

    private int scalar(String sql) throws SQLException {
        try (Statement statement = db.createStatement(); ResultSet result = statement.executeQuery(sql)) {
            assertTrue(result.next());
            return result.getInt(1);
        }
    }
}
