package pl.dailyquests;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.*;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CratePurchaseStoreTest {
    private static final UUID PLAYER = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final String REWARD = "material: DIAMOND\namount: 6\ncontents: {}\n";
    private final Logger logger = Logger.getLogger("crate-test");
    private Connection db;
    private CratePurchaseStore store;
    @TempDir Path temp;

    @BeforeEach void connect() throws SQLException {
        db = DriverManager.getConnection("jdbc:sqlite::memory:");
        initialize();
    }
    @AfterEach void close() throws SQLException { db.close(); }

    @Test void purchaseDebitsOnceAndPreservesExactOutcome() throws SQLException {
        assertTrue(store.reserve(PLAYER, 20, REWARD));
        assertFalse(store.reserve(PLAYER, 10, "different reward"));
        assertEquals(80, scalar("SELECT stars FROM dq_wallet"));
        assertEquals(new CratePurchaseStore.Purchase(20, REWARD), store.find(PLAYER));
        assertTrue(db.getAutoCommit());
    }

    @Test void insufficientBalanceNeverCreatesPaidOutcome() throws SQLException {
        assertFalse(store.reserve(PLAYER, 101, REWARD));
        assertEquals(100, scalar("SELECT stars FROM dq_wallet"));
        assertNull(store.find(PLAYER));
    }

    @Test void pendingInsertFailureRollsBackDebit() throws SQLException {
        execute("CREATE TRIGGER reject_pending BEFORE INSERT ON dq_crate_pending BEGIN SELECT RAISE(FAIL,'disk failure'); END");
        assertThrows(SQLException.class, () -> store.reserve(PLAYER, 20, REWARD));
        assertEquals(100, scalar("SELECT stars FROM dq_wallet"));
        assertNull(store.find(PLAYER));
        assertTrue(db.getAutoCommit());
    }

    @Test void restartKeepsPaidOutcomeAndDoesNotRefundOrReroll() throws SQLException {
        db.close();
        String url = "jdbc:sqlite:" + temp.resolve("dailyquests.db");
        db = DriverManager.getConnection(url);
        initialize();
        assertTrue(store.reserve(PLAYER, 20, REWARD));
        db.close();
        db = DriverManager.getConnection(url);
        store = new CratePurchaseStore(db, logger);
        assertEquals(new CratePurchaseStore.Purchase(20, REWARD), store.find(PLAYER));
        assertEquals(80, scalar("SELECT stars FROM dq_wallet"));
        assertFalse(store.reserve(PLAYER, 20, "reroll"));
    }

    @Test void completedRewardAndStatisticsCanOnlyBeDeliveredOnce() throws SQLException {
        store.reserve(PLAYER, 20, REWARD);
        AtomicInteger delivered = new AtomicInteger();
        assertTrue(store.complete(PLAYER, REWARD, true, delivered::incrementAndGet, () -> fail("No rollback")));
        assertFalse(store.complete(PLAYER, REWARD, true, delivered::incrementAndGet, () -> fail("No rollback")));
        assertEquals(1, delivered.get());
        assertEquals(1, scalar("SELECT opened FROM dq_crate_stats"));
        assertEquals(1, scalar("SELECT legendary FROM dq_crate_stats"));
        assertEquals(80, scalar("SELECT stars FROM dq_wallet"));
        assertNull(store.find(PLAYER));
    }

    @Test void changedExpectedOutcomeCannotConsumeAnotherReward() throws SQLException {
        store.reserve(PLAYER, 20, REWARD);
        assertFalse(store.complete(PLAYER, "other", false, () -> fail("Wrong reward"), () -> {}));
        assertNotNull(store.find(PLAYER));
        assertEquals(0, scalar("SELECT COUNT(*) FROM dq_crate_stats"));
    }

    @Test void statisticsFailureLeavesRewardPendingWithoutGivingItems() throws SQLException {
        store.reserve(PLAYER, 20, REWARD);
        execute("CREATE TRIGGER reject_stats BEFORE INSERT ON dq_crate_stats BEGIN SELECT RAISE(FAIL,'stats failure'); END");
        assertThrows(SQLException.class, () -> store.complete(PLAYER, REWARD, false, () -> fail("No items"), () -> fail("No change")));
        assertNotNull(store.find(PLAYER));
        assertEquals(0, scalar("SELECT COUNT(*) FROM dq_crate_stats"));
    }

    @Test void partialInventoryFailureRestoresItemsAndAllowsRetry() throws SQLException {
        store.reserve(PLAYER, 20, REWARD);
        AtomicInteger items = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> store.complete(PLAYER, REWARD, false, () -> {
            items.set(6);
            throw new IllegalStateException("Inventory failure");
        }, () -> items.set(0)));
        assertEquals(0, items.get());
        assertNotNull(store.find(PLAYER));
        assertEquals(0, scalar("SELECT COUNT(*) FROM dq_crate_stats"));
        assertTrue(store.complete(PLAYER, REWARD, false, () -> items.set(6), () -> items.set(0)));
        assertEquals(6, items.get());
    }

    @Test void deferredCommitFailureRestoresInventoryAndPendingReward() throws SQLException {
        store.reserve(PLAYER, 20, REWARD);
        execute("PRAGMA foreign_keys=ON");
        execute("DROP TABLE dq_crate_stats");
        execute("CREATE TABLE owners(uuid TEXT PRIMARY KEY)");
        execute("CREATE TABLE dq_crate_stats(uuid TEXT PRIMARY KEY,opened INTEGER,legendary INTEGER,FOREIGN KEY(uuid) REFERENCES owners(uuid) DEFERRABLE INITIALLY DEFERRED)");
        AtomicInteger delivered = new AtomicInteger(), restored = new AtomicInteger();
        assertThrows(SQLException.class, () -> store.complete(PLAYER, REWARD, false, delivered::incrementAndGet, restored::incrementAndGet));
        assertEquals(1, delivered.get());
        assertEquals(1, restored.get());
        assertNotNull(store.find(PLAYER));
        assertEquals(0, scalar("SELECT COUNT(*) FROM dq_crate_stats"));
        assertTrue(db.getAutoCommit());
    }

    @Test void failedConnectionResetAfterCommitDoesNotUndoDeliveredReward() throws SQLException {
        store.reserve(PLAYER, 20, REWARD);
        Connection failing = spy(db);
        doThrow(new SQLException("connection reset failed")).when(failing).setAutoCommit(true);
        CratePurchaseStore checked = new CratePurchaseStore(failing, logger);
        AtomicInteger delivered = new AtomicInteger(), restored = new AtomicInteger();
        assertTrue(checked.complete(PLAYER, REWARD, false, delivered::incrementAndGet, restored::incrementAndGet));
        assertEquals(1, delivered.get());
        assertEquals(0, restored.get());
        assertNull(store.find(PLAYER));
    }

    @Test void failedRollbackNeverEnablesAutoCommitOnUnfinishedDebit() throws SQLException {
        execute("CREATE TRIGGER reject_pending BEFORE INSERT ON dq_crate_pending BEGIN SELECT RAISE(FAIL,'disk failure'); END");
        Connection failing = spy(db);
        doThrow(new SQLException("rollback failed")).when(failing).rollback();
        CratePurchaseStore checked = new CratePurchaseStore(failing, logger);
        assertThrows(SQLException.class, () -> checked.reserve(PLAYER, 20, REWARD));
        verify(failing, never()).setAutoCommit(true);
        assertFalse(db.getAutoCommit());
        db.rollback();
        db.setAutoCommit(true);
        assertEquals(100, scalar("SELECT stars FROM dq_wallet"));
    }

    @Test void operationsRefuseAnotherOwnersTransaction() throws SQLException {
        db.setAutoCommit(false);
        assertThrows(SQLException.class, () -> store.reserve(PLAYER, 20, REWARD));
        assertThrows(SQLException.class, () -> store.complete(PLAYER, REWARD, false, () -> fail("No delivery"), () -> {}));
        assertFalse(db.getAutoCommit());
        db.rollback();
        db.setAutoCommit(true);
    }

    private void initialize() throws SQLException {
        execute("CREATE TABLE dq_wallet(uuid TEXT PRIMARY KEY,stars INTEGER NOT NULL)");
        execute("CREATE TABLE dq_crate_stats(uuid TEXT PRIMARY KEY,opened INTEGER NOT NULL,legendary INTEGER NOT NULL)");
        execute("INSERT INTO dq_wallet VALUES('" + PLAYER + "',100)");
        store = new CratePurchaseStore(db, logger);
    }
    private void execute(String sql) throws SQLException { try (Statement statement = db.createStatement()) { statement.executeUpdate(sql); } }
    private int scalar(String sql) throws SQLException {
        try (Statement statement = db.createStatement(); ResultSet result = statement.executeQuery(sql)) { assertTrue(result.next()); return result.getInt(1); }
    }
}
