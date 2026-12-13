package pl.dailyquests;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class QuestRewardStoreTest {
    private Connection db;
    private QuestRewardStore store;
    private final UUID player = UUID.randomUUID();
    private final String day = "2026-12-13";

    @BeforeEach void setup() throws Exception {
        db = DriverManager.getConnection("jdbc:sqlite::memory:");
        sql("CREATE TABLE player_tasks(uuid TEXT,day TEXT,task_id TEXT,progress INTEGER,claimed INTEGER)");
        sql("CREATE TABLE player_stats(uuid TEXT PRIMARY KEY,total_completed INTEGER DEFAULT 0)");
        sql("CREATE TABLE dq_wallet(uuid TEXT PRIMARY KEY,stars INTEGER)");
        sql("CREATE TABLE weekly_tasks(uuid TEXT,week TEXT,challenge_id TEXT,progress INTEGER,claimed INTEGER)");
        sql("CREATE TABLE daily_set_rewards(uuid TEXT,day TEXT,dimension TEXT,PRIMARY KEY(uuid,day,dimension))");
        store = new QuestRewardStore(db, Logger.getAnonymousLogger());
    }

    @AfterEach void close() throws Exception { db.close(); }

    @Test void dailyClaimCreditsCurrencyAndStatsExactlyOnce() throws Exception {
        addTask("one", 10);
        assertTrue(store.claimTask(player, day, "one", 10, 3));
        assertFalse(store.claimTask(player, day, "one", 10, 3));
        assertEquals(1, count("SELECT claimed FROM player_tasks"));
        assertEquals(3, count("SELECT stars FROM dq_wallet"));
        assertEquals(1, count("SELECT total_completed FROM player_stats"));
    }

    @Test void failedWalletWriteLeavesRewardAvailableWithoutStats() throws Exception {
        addTask("one", 10);
        sql("CREATE TRIGGER broken_wallet BEFORE INSERT ON dq_wallet BEGIN SELECT RAISE(ABORT,'disk error'); END");
        assertFalse(store.claimTask(player, day, "one", 10, 3));
        assertEquals(0, count("SELECT claimed FROM player_tasks"));
        assertEquals(0, count("SELECT COUNT(*) FROM player_stats"));
        assertTrue(db.getAutoCommit());
        sql("DROP TRIGGER broken_wallet");
        assertTrue(store.claimTask(player, day, "one", 10, 3));
        assertEquals(3, count("SELECT stars FROM dq_wallet"));
    }

    @Test void staleIncompleteAndDuplicateAssignmentsCannotBeClaimed() throws Exception {
        addTask("one", 9);
        assertFalse(store.claimTask(player, day, "one", 10, 3));
        assertFalse(store.claimTask(player, "2026-12-14", "one", 1, 3));
        assertFalse(store.claimTask(player, day, "different", 1, 3));
        addTask("one", 9);
        assertFalse(store.claimTask(player, day, "one", 1, 3));
        assertEquals(0, count("SELECT SUM(claimed) FROM player_tasks"));
        assertEquals(0, count("SELECT COUNT(*) FROM dq_wallet"));
    }

    @Test void weeklyClaimChecksIdentityAndCreditsOnce() throws Exception {
        sql("INSERT INTO weekly_tasks VALUES('" + player + "','2026-W50','CRAFT',50,0)");
        assertFalse(store.claimWeekly(player, "2026-W50", "KILL", 10, 10));
        assertTrue(store.claimWeekly(player, "2026-W50", "CRAFT", 50, 10));
        assertFalse(store.claimWeekly(player, "2026-W50", "CRAFT", 50, 10));
        assertEquals(10, count("SELECT stars FROM dq_wallet"));
    }

    @Test void setBonusIsOncePerDayAndDimensionAndRollsBackOnFailure() throws Exception {
        sql("CREATE TRIGGER broken_wallet BEFORE INSERT ON dq_wallet BEGIN SELECT RAISE(ABORT,'disk error'); END");
        assertFalse(store.claimSet(player, day, "OVERWORLD"));
        assertEquals(0, count("SELECT COUNT(*) FROM daily_set_rewards"));
        sql("DROP TRIGGER broken_wallet");
        assertTrue(store.claimSet(player, day, "OVERWORLD"));
        assertFalse(store.claimSet(player, day, "OVERWORLD"));
        assertTrue(store.claimSet(player, day, "THE_END"));
        assertEquals(10, count("SELECT stars FROM dq_wallet"));
    }

    @Test void doesNotCommitAnUnrelatedTransaction() throws Exception {
        db.setAutoCommit(false);
        addTask("one", 10);
        assertFalse(store.claimTask(player, day, "one", 10, 3));
        assertFalse(db.getAutoCommit());
        db.rollback();
        db.setAutoCommit(true);
        assertEquals(0, count("SELECT COUNT(*) FROM player_tasks"));
    }

    private void addTask(String id, int progress) throws Exception {
        sql("INSERT INTO player_tasks VALUES('" + player + "','" + day + "','" + id + "'," + progress + ",0)");
    }
    private void sql(String sql) throws Exception { try (var s = db.createStatement()) { s.execute(sql); } }
    private int count(String sql) throws Exception {
        try (var s = db.createStatement(); ResultSet result = s.executeQuery(sql)) { assertTrue(result.next()); return result.getInt(1); }
    }
}
