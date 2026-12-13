package pl.dailyquests;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WorldRewardTransactionTest {
    private Connection db;

    @BeforeEach void connect() throws SQLException {
        db = DriverManager.getConnection("jdbc:sqlite::memory:");
        execute("CREATE TABLE wallet(stars INTEGER NOT NULL)");
        execute("INSERT INTO wallet VALUES(20)");
        execute("CREATE TABLE rewards(id TEXT PRIMARY KEY,day TEXT NOT NULL)");
    }

    @AfterEach void close() throws SQLException { db.close(); }

    @Test void purchaseCommitsPaymentRecordAndDeliveryTogether() throws SQLException {
        AtomicInteger delivered = new AtomicInteger();
        assertTrue(WorldRewardTransaction.complete(db, this::reserveMap, delivered::incrementAndGet,
                () -> fail("Successful delivery must remain")));
        assertEquals(15, scalar("SELECT stars FROM wallet"));
        assertEquals(1, scalar("SELECT COUNT(*) FROM rewards"));
        assertEquals(1, delivered.get());
        assertTrue(db.getAutoCommit());
    }

    @Test void recordFailureDoesNotChargeWalletOrStartDelivery() throws SQLException {
        execute("CREATE TRIGGER reject_reward BEFORE INSERT ON rewards BEGIN SELECT RAISE(FAIL,'disk write rejected'); END");
        assertThrows(SQLException.class, () -> WorldRewardTransaction.complete(db, this::reserveMap,
                () -> fail("No world or inventory mutation before successful reservation"), () -> fail("No delivery to undo")));
        assertEquals(20, scalar("SELECT stars FROM wallet"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM rewards"));
        assertTrue(db.getAutoCommit());
    }

    @Test void failedChestOrInventoryDeliveryRestoresPaymentAndWorld() throws SQLException {
        AtomicInteger state = new AtomicInteger(0), restored = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> WorldRewardTransaction.complete(db, this::reserveMap, () -> {
            state.set(1);
            throw new IllegalStateException("Map inventory unavailable after chest creation");
        }, () -> { state.set(0); restored.incrementAndGet(); }));
        assertEquals(0, state.get());
        assertEquals(1, restored.get());
        assertEquals(20, scalar("SELECT stars FROM wallet"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM rewards"));
    }

    @Test void deferredCommitFailureRestoresAlreadyDeliveredReward() throws SQLException {
        execute("PRAGMA foreign_keys=ON");
        execute("CREATE TABLE valid_owners(id TEXT PRIMARY KEY)");
        execute("CREATE TABLE pending(id TEXT REFERENCES valid_owners(id) DEFERRABLE INITIALLY DEFERRED)");
        AtomicInteger delivered = new AtomicInteger(), restored = new AtomicInteger();
        assertThrows(SQLException.class, () -> WorldRewardTransaction.complete(db, () -> {
            reserveMap();
            execute("INSERT INTO pending VALUES('missing owner')");
            return true;
        }, delivered::incrementAndGet, restored::incrementAndGet));
        assertEquals(1, delivered.get());
        assertEquals(1, restored.get());
        assertEquals(20, scalar("SELECT stars FROM wallet"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM rewards"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM pending"));
    }

    @Test void soupClaimFailureCanBeRetriedAndThenDeliveredOnlyOnce() throws SQLException {
        AtomicInteger portions = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> WorldRewardTransaction.complete(db, this::reserveSoup,
                () -> { portions.set(1); throw new IllegalStateException("Second portion failed"); }, () -> portions.set(0)));
        assertEquals(0, scalar("SELECT COUNT(*) FROM rewards"));
        assertTrue(WorldRewardTransaction.complete(db, this::reserveSoup, () -> portions.set(3), () -> portions.set(0)));
        assertFalse(WorldRewardTransaction.complete(db, this::reserveSoup,
                () -> fail("Duplicate click must not deliver"), () -> fail("No duplicate mutation")));
        assertEquals(3, portions.get());
        assertEquals(1, scalar("SELECT COUNT(*) FROM rewards"));
    }

    @Test void insufficientBalanceRollsBackReservationWithoutDelivery() throws SQLException {
        execute("UPDATE wallet SET stars=0");
        assertFalse(WorldRewardTransaction.complete(db, this::reserveMap,
                () -> fail("Unpaid map"), () -> fail("Nothing changed")));
        assertEquals(0, scalar("SELECT COUNT(*) FROM rewards"));
        assertTrue(db.getAutoCommit());
    }

    @Test void refusesAnAlreadyOpenTransactionWithoutCommittingIt() throws SQLException {
        db.setAutoCommit(false);
        execute("UPDATE wallet SET stars=19");
        assertThrows(SQLException.class, () -> WorldRewardTransaction.complete(db, this::reserveMap,
                () -> fail("Other transaction owns connection"), () -> {}));
        assertFalse(db.getAutoCommit());
        db.rollback();
        db.setAutoCommit(true);
        assertEquals(20, scalar("SELECT stars FROM wallet"));
    }

    @Test void failureRestoringAutoCommitAfterCommitNeverUndoesDeliveredItems() throws SQLException {
        Connection connection = mock(Connection.class);
        when(connection.getAutoCommit()).thenReturn(true);
        doThrow(new SQLException("Connection mode unavailable")).when(connection).setAutoCommit(true);
        AtomicInteger delivered = new AtomicInteger(), restored = new AtomicInteger();
        assertTrue(WorldRewardTransaction.complete(connection, () -> true,
                delivered::incrementAndGet, restored::incrementAndGet));
        verify(connection).commit();
        verify(connection, never()).rollback();
        assertEquals(1, delivered.get());
        assertEquals(0, restored.get());
    }

    @Test void restorationErrorDoesNotHideOriginalFailureOrLeaveDatabaseCommitted() throws SQLException {
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> WorldRewardTransaction.complete(db, this::reserveMap,
                        () -> { throw new IllegalStateException("delivery failed"); },
                        () -> { throw new IllegalStateException("world restoration failed"); }));
        assertEquals("delivery failed", failure.getMessage());
        assertEquals(1, failure.getSuppressed().length);
        assertEquals(20, scalar("SELECT stars FROM wallet"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM rewards"));
    }

    @Test void failedRollbackNeverEnablesAutoCommitOnUnfinishedReservation() throws SQLException {
        Connection connection = mock(Connection.class);
        when(connection.getAutoCommit()).thenReturn(true);
        doThrow(new SQLException("Rollback failed")).when(connection).rollback();
        AtomicInteger restored = new AtomicInteger();
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> WorldRewardTransaction.complete(connection, () -> true,
                        () -> { throw new IllegalStateException("Delivery failed"); }, restored::incrementAndGet));
        assertEquals(1, restored.get());
        assertEquals(1, failure.getSuppressed().length);
        verify(connection).setAutoCommit(false);
        verify(connection, never()).setAutoCommit(true);
        verify(connection, never()).commit();
    }

    private boolean reserveMap() throws SQLException {
        if (execute("UPDATE wallet SET stars=stars-5 WHERE stars>=5") != 1) return false;
        execute("INSERT INTO rewards VALUES('map','2026-12-13')");
        return true;
    }

    private boolean reserveSoup() throws SQLException {
        return execute("INSERT OR IGNORE INTO rewards VALUES('soup','2026-12-13')") == 1;
    }

    private int execute(String sql) throws SQLException {
        try (Statement statement = db.createStatement()) { return statement.executeUpdate(sql); }
    }

    private int scalar(String sql) throws SQLException {
        try (Statement statement = db.createStatement(); ResultSet result = statement.executeQuery(sql)) {
            assertTrue(result.next());
            return result.getInt(1);
        }
    }
}
