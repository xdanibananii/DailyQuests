package pl.dailyquests;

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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SharedStorageStoreTest {
    private Connection db;
    private SharedStorageStore store;

    @BeforeEach void connect() throws SQLException {
        db = DriverManager.getConnection("jdbc:sqlite::memory:");
        execute("CREATE TABLE filip_shared_items(id INTEGER PRIMARY KEY AUTOINCREMENT,item_data TEXT NOT NULL,deposited_at INTEGER NOT NULL)");
        store = new SharedStorageStore(db, Logger.getAnonymousLogger());
    }

    @AfterEach void close() throws SQLException { db.close(); }

    @Test void depositCommitsOneRowOnlyAfterRemovingTheExactInventorySnapshot() throws SQLException {
        AtomicReference<String> inventory = new AtomicReference<>("named enchanted stack");

        assertTrue(store.deposit(inventory.get(), () -> inventory.set(null), () -> fail("No rollback expected")));

        assertNull(inventory.get());
        assertEquals("named enchanted stack", data(1));
        assertEquals(1, count());
        assertTrue(db.getAutoCommit());
    }

    @Test void depositWriteFailureLeavesInventoryUntouched() throws SQLException {
        execute("CREATE TRIGGER reject_insert BEFORE INSERT ON filip_shared_items BEGIN SELECT RAISE(FAIL,'read only'); END");
        AtomicInteger removed = new AtomicInteger();

        assertThrows(SQLException.class,
                () -> store.deposit("stack", removed::incrementAndGet, () -> fail("Inventory unchanged")));

        assertEquals(0, removed.get());
        assertEquals(0, count());
        assertTrue(db.getAutoCommit());
    }

    @Test void depositInventoryFailureRestoresTheSnapshotAndRollsBackTheRow() throws SQLException {
        AtomicReference<String> inventory = new AtomicReference<>("original stack and metadata");

        assertThrows(IllegalStateException.class, () -> store.deposit("serialized stack", () -> {
            inventory.set(null);
            throw new IllegalStateException("Inventory change interrupted");
        }, () -> inventory.set("original stack and metadata")));

        assertEquals("original stack and metadata", inventory.get());
        assertEquals(0, count());
        assertTrue(db.getAutoCommit());
    }

    @Test void depositCommitFailureRestoresInventoryAndRemovesUncommittedRow() throws SQLException {
        execute("PRAGMA foreign_keys=ON");
        execute("CREATE TABLE item_types(data TEXT PRIMARY KEY)");
        execute("DROP TABLE filip_shared_items");
        execute("CREATE TABLE filip_shared_items(id INTEGER PRIMARY KEY AUTOINCREMENT,item_data TEXT NOT NULL,deposited_at INTEGER NOT NULL,"
                + "FOREIGN KEY(item_data) REFERENCES item_types(data) DEFERRABLE INITIALLY DEFERRED)");
        AtomicInteger removed = new AtomicInteger(), restored = new AtomicInteger();

        assertThrows(SQLException.class, () -> store.deposit("unregistered stack", removed::incrementAndGet, restored::incrementAndGet));

        assertEquals(1, removed.get());
        assertEquals(1, restored.get());
        assertEquals(0, count());
        assertTrue(db.getAutoCommit());
    }

    @Test void fullWithdrawalIsCommittedOnlyOnce() throws SQLException {
        seed(1, "64 diamonds");
        AtomicInteger received = new AtomicInteger();

        assertTrue(store.withdraw(1, "64 diamonds", null, received::incrementAndGet, () -> fail("No rollback")));
        assertFalse(store.withdraw(1, "64 diamonds", null, received::incrementAndGet, () -> fail("No mutation")));

        assertEquals(1, received.get());
        assertEquals(0, count());
        assertTrue(db.getAutoCommit());
    }

    @Test void removedRowDoesNotRedirectAnOldPageClickToTheFollowingStack() throws SQLException {
        seed(1, "one stone");
        seed(2, "valuable sword");
        assertTrue(store.withdraw(1, "one stone", null, () -> {}, () -> {}));

        assertFalse(store.withdraw(1, "one stone", null, () -> fail("Old panel cannot withdraw another item"), () -> {}));

        assertEquals("valuable sword", data(2));
        assertEquals(1, count());
    }

    @Test void partialWithdrawalInvalidatesAnotherPlayersOlderStackSnapshot() throws SQLException {
        seed(1, "64 diamonds");
        AtomicInteger received = new AtomicInteger();

        assertTrue(store.withdraw(1, "64 diamonds", "63 diamonds", received::incrementAndGet, () -> fail("No rollback")));
        assertFalse(store.withdraw(1, "64 diamonds", null, received::incrementAndGet, () -> fail("No mutation")));
        assertEquals("63 diamonds", data(1));
        assertTrue(store.withdraw(1, "63 diamonds", "62 diamonds", received::incrementAndGet, () -> fail("No rollback")));

        assertEquals(2, received.get());
        assertEquals("62 diamonds", data(1));
        assertTrue(db.getAutoCommit());
    }

    @Test void withdrawalFailureRestoresInventoryAndOriginalSerializedStack() throws SQLException {
        seed(1, "full shulker with named items");
        AtomicReference<String> inventory = new AtomicReference<>("original inventory");

        assertThrows(IllegalStateException.class, () -> store.withdraw(1, "full shulker with named items", null, () -> {
            inventory.set("partially changed inventory");
            throw new IllegalStateException("Inventory update failed");
        }, () -> inventory.set("original inventory")));

        assertEquals("original inventory", inventory.get());
        assertEquals("full shulker with named items", data(1));
        assertTrue(db.getAutoCommit());
    }

    @Test void withdrawalCommitFailureRestoresBothSides() throws SQLException {
        execute("PRAGMA foreign_keys=ON");
        execute("CREATE TABLE parent(id INTEGER PRIMARY KEY)");
        execute("CREATE TABLE deferred_guard(parent_id INTEGER REFERENCES parent(id) DEFERRABLE INITIALLY DEFERRED)");
        execute("CREATE TRIGGER deferred_delete AFTER DELETE ON filip_shared_items BEGIN INSERT INTO deferred_guard VALUES(42); END");
        seed(1, "valuable stack");
        AtomicInteger received = new AtomicInteger(), restored = new AtomicInteger();

        assertThrows(SQLException.class,
                () -> store.withdraw(1, "valuable stack", null, received::incrementAndGet, restored::incrementAndGet));

        assertEquals(1, received.get());
        assertEquals(1, restored.get());
        assertEquals("valuable stack", data(1));
        assertTrue(db.getAutoCommit());
    }

    @Test void failedPartialUpdateDoesNotGiveItems() throws SQLException {
        seed(1, "64 diamonds");
        execute("CREATE TRIGGER reject_update BEFORE UPDATE ON filip_shared_items BEGIN SELECT RAISE(FAIL,'locked'); END");

        assertThrows(SQLException.class, () -> store.withdraw(1, "64 diamonds", "63 diamonds",
                () -> fail("SQL reservation failed"), () -> fail("Inventory unchanged")));

        assertEquals("64 diamonds", data(1));
        assertTrue(db.getAutoCommit());
    }

    @Test void transferRefusesToCommitSomebodyElsesTransaction() throws SQLException {
        db.setAutoCommit(false);
        seed(1, "other pending work");

        assertThrows(SQLException.class, () -> store.deposit("stack", () -> fail("No mutation"), () -> {}));
        assertThrows(SQLException.class, () -> store.withdraw(1, "other pending work", null, () -> fail("No mutation"), () -> {}));
        assertFalse(db.getAutoCommit());
        db.rollback();
        db.setAutoCommit(true);
        assertEquals(0, count());
    }

    @Test void cleanupFailureAfterCommitDoesNotRollBackOrReportFailedDeposit() throws SQLException {
        Connection failingCleanup = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{Connection.class}, (proxy, method, args) -> {
                    if (method.getName().equals("setAutoCommit") && Boolean.TRUE.equals(args[0]))
                        throw new SQLException("Cannot restore connection mode");
                    try { return method.invoke(db, args); }
                    catch (InvocationTargetException ex) { throw ex.getCause(); }
                });
        SharedStorageStore guarded = new SharedStorageStore(failingCleanup, Logger.getAnonymousLogger());
        AtomicInteger removed = new AtomicInteger(), restored = new AtomicInteger();

        assertTrue(guarded.deposit("committed stack", removed::incrementAndGet, restored::incrementAndGet));

        assertEquals(1, removed.get());
        assertEquals(0, restored.get());
        assertEquals("committed stack", data(1));
        assertFalse(db.getAutoCommit());
        db.setAutoCommit(true);
    }

    @Test void failedRollbackNeverEnablesAutoCommitOnAnUnfinishedTransfer() throws SQLException {
        Connection failingRollback = spy(db);
        doThrow(new SQLException("Rollback failed")).when(failingRollback).rollback();
        SharedStorageStore guarded = new SharedStorageStore(failingRollback, Logger.getAnonymousLogger());
        AtomicInteger restored = new AtomicInteger();

        assertThrows(IllegalStateException.class, () -> guarded.deposit("uncommitted stack", () -> {
            throw new IllegalStateException("Inventory change failed");
        }, restored::incrementAndGet));

        verify(failingRollback, never()).setAutoCommit(true);
        assertFalse(db.getAutoCommit());
        assertEquals(1, restored.get());
        db.rollback();
        db.setAutoCommit(true);
        assertEquals(0, count());
    }

    private void seed(long id, String data) throws SQLException {
        try (var insert = db.prepareStatement("INSERT INTO filip_shared_items VALUES(?,?,0)")) {
            insert.setLong(1, id); insert.setString(2, data); insert.executeUpdate();
        }
    }

    private void execute(String sql) throws SQLException {
        try (Statement statement = db.createStatement()) { statement.executeUpdate(sql); }
    }

    private String data(long id) throws SQLException {
        try (var statement = db.prepareStatement("SELECT item_data FROM filip_shared_items WHERE id=?")) {
            statement.setLong(1, id);
            try (ResultSet rows = statement.executeQuery()) { return rows.next() ? rows.getString(1) : null; }
        }
    }

    private long count() throws SQLException {
        try (Statement statement = db.createStatement(); ResultSet result = statement.executeQuery("SELECT COUNT(*) FROM filip_shared_items")) {
            assertTrue(result.next());
            return result.getLong(1);
        }
    }
}
