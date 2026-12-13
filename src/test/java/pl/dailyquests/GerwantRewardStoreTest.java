package pl.dailyquests;

import org.junit.jupiter.api.*;

import java.sql.*;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GerwantRewardStoreTest {
    private static final UUID PLAYER = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private final Logger logger = Logger.getLogger("gerwant-test");
    private Connection db;

    @BeforeEach void connect() throws SQLException {
        db = DriverManager.getConnection("jdbc:sqlite::memory:");
        execute("CREATE TABLE gerwant_contracts(uuid TEXT,day TEXT,slot INTEGER,contract_id TEXT,progress INTEGER,claimed INTEGER,PRIMARY KEY(uuid,day,slot))");
        execute("CREATE TABLE dq_wallet(uuid TEXT PRIMARY KEY,stars INTEGER NOT NULL)");
        execute("INSERT INTO gerwant_contracts VALUES('" + PLAYER + "','2026-12-13',0,'zombie_horde',20,0)");
    }
    @AfterEach void close() throws SQLException { db.close(); }

    @Test void contractStarsAndPhysicalRewardAreClaimedOnce() throws SQLException {
        AtomicInteger granted = new AtomicInteger();
        assertTrue(claim(db, "zombie_horde", 20, granted::incrementAndGet, () -> fail("No restore")));
        assertFalse(claim(db, "zombie_horde", 20, granted::incrementAndGet, () -> fail("No restore")));
        assertEquals(1, granted.get());
        assertEquals(1, scalar("SELECT claimed FROM gerwant_contracts"));
        assertEquals(3, scalar("SELECT stars FROM dq_wallet"));
        assertTrue(db.getAutoCommit());
    }

    @Test void incompleteOrDifferentContractCannotBeClaimed() throws SQLException {
        assertFalse(claim(db, "zombie_horde", 21, () -> fail("Incomplete"), () -> {}));
        assertFalse(claim(db, "replacement", 20, () -> fail("Old GUI"), () -> {}));
        assertEquals(0, scalar("SELECT claimed FROM gerwant_contracts"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM dq_wallet"));
    }

    @Test void walletFailureDoesNotMarkContractOrGrantPhysicalReward() throws SQLException {
        execute("CREATE TRIGGER reject_wallet BEFORE INSERT ON dq_wallet BEGIN SELECT RAISE(FAIL,'wallet unavailable'); END");
        assertThrows(SQLException.class, () -> claim(db, "zombie_horde", 20, () -> fail("No reward"), () -> fail("Nothing changed")));
        assertEquals(0, scalar("SELECT claimed FROM gerwant_contracts"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM dq_wallet"));
        assertTrue(db.getAutoCommit());
    }

    @Test void partialPhysicalRewardFailureRollsBackItemsXpWalletAndClaim() throws SQLException {
        AtomicInteger items = new AtomicInteger(), xp = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> claim(db, "zombie_horde", 20, () -> {
            items.set(1); xp.set(100);
            throw new IllegalStateException("XP event failure");
        }, () -> { items.set(0); xp.set(0); }));
        assertEquals(0, items.get()); assertEquals(0, xp.get());
        assertEquals(0, scalar("SELECT claimed FROM gerwant_contracts"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM dq_wallet"));
    }

    @Test void commitFailureRestoresPhysicalRewardAndAllSql() throws SQLException {
        execute("PRAGMA foreign_keys=ON");
        execute("DROP TABLE dq_wallet");
        execute("CREATE TABLE owners(uuid TEXT PRIMARY KEY)");
        execute("CREATE TABLE dq_wallet(uuid TEXT PRIMARY KEY,stars INTEGER NOT NULL,FOREIGN KEY(uuid) REFERENCES owners(uuid) DEFERRABLE INITIALLY DEFERRED)");
        AtomicInteger granted = new AtomicInteger(), restored = new AtomicInteger();
        assertThrows(SQLException.class, () -> claim(db, "zombie_horde", 20, granted::incrementAndGet, restored::incrementAndGet));
        assertEquals(1, granted.get()); assertEquals(1, restored.get());
        assertEquals(0, scalar("SELECT claimed FROM gerwant_contracts"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM dq_wallet"));
        assertTrue(db.getAutoCommit());
    }

    @Test void walletSaturatesInsteadOfWrappingNegative() throws SQLException {
        execute("INSERT INTO dq_wallet VALUES('" + PLAYER + "',2147483646)");
        assertTrue(claim(db, "zombie_horde", 20, () -> {}, () -> {}));
        assertEquals(Integer.MAX_VALUE, scalar("SELECT stars FROM dq_wallet"));
    }

    @Test void committedRewardIsNotReportedAsFailedWhenConnectionResetFails() throws SQLException {
        Connection failing = spy(db);
        doThrow(new SQLException("reset failed")).when(failing).setAutoCommit(true);
        AtomicInteger restored = new AtomicInteger();
        assertTrue(claim(failing, "zombie_horde", 20, () -> {}, restored::incrementAndGet));
        assertEquals(0, restored.get());
        assertEquals(1, scalar("SELECT claimed FROM gerwant_contracts"));
        assertEquals(3, scalar("SELECT stars FROM dq_wallet"));
    }

    @Test void claimCannotTakeOwnershipOfExistingTransaction() throws SQLException {
        db.setAutoCommit(false);
        assertThrows(SQLException.class, () -> claim(db, "zombie_horde", 20, () -> fail("No reward"), () -> {}));
        assertFalse(db.getAutoCommit());
        db.rollback(); db.setAutoCommit(true);
    }

    private boolean claim(Connection connection, String id, int required, Runnable give, Runnable restore) throws SQLException {
        return GerwantRewardStore.claim(connection, logger, PLAYER, "2026-12-13", 0, id, required, 3, give, restore);
    }
    private void execute(String sql) throws SQLException { try (Statement statement = db.createStatement()) { statement.executeUpdate(sql); } }
    private int scalar(String sql) throws SQLException {
        try (Statement statement = db.createStatement(); ResultSet result = statement.executeQuery(sql)) { assertTrue(result.next()); return result.getInt(1); }
    }
}
