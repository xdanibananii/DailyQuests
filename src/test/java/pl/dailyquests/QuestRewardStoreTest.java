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
        sql("CREATE TABLE player_stats(uuid TEXT PRIMARY KEY,total_completed INTEGER DEFAULT 0,streak INTEGER DEFAULT 0,last_streak_day TEXT DEFAULT '')");
        sql("CREATE TABLE dq_wallet(uuid TEXT PRIMARY KEY,stars INTEGER)");
        sql("CREATE TABLE weekly_tasks(uuid TEXT,week TEXT,challenge_id TEXT,progress INTEGER,claimed INTEGER,PRIMARY KEY(uuid,week))");
        WeeklyProgressStore.initialize(db);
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
        WeeklyProgressStore.initialize(db);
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

    @Test void streakAndBonusRollBackTogetherThenRetryOnce() throws Exception {
        sql("INSERT INTO player_stats(uuid,streak,last_streak_day) VALUES('" + player + "',6,'2026-12-12')");
        sql("CREATE TRIGGER broken_streak BEFORE UPDATE ON player_stats BEGIN SELECT RAISE(ABORT,'disk error'); END");
        assertFalse(store.claimSetWithStreak(player, day, "OVERWORLD").claimed());
        assertEquals(0, count("SELECT COUNT(*) FROM daily_set_rewards"));
        assertEquals(0, count("SELECT COUNT(*) FROM dq_wallet"));
        sql("DROP TRIGGER broken_streak");
        QuestRewardStore.SetClaim result = store.claimSetWithStreak(player, day, "OVERWORLD");
        assertTrue(result.claimed());
        assertEquals(7, result.streak());
        assertEquals(7, count("SELECT streak FROM player_stats"));
        assertFalse(store.claimSetWithStreak(player, day, "OVERWORLD").claimed());
        assertEquals(5, count("SELECT stars FROM dq_wallet"));
    }

    @Test void streakRestartsAfterGapAndOtherDimensionsDoNotExtendIt() throws Exception {
        sql("INSERT INTO player_stats(uuid,streak,last_streak_day) VALUES('" + player + "',6,'2026-12-11')");
        assertEquals(0, store.claimSetWithStreak(player, day, "NETHER").streak());
        assertEquals(6, count("SELECT streak FROM player_stats"));
        assertEquals(1, store.claimSetWithStreak(player, day, "OVERWORLD").streak());
        assertEquals(1, count("SELECT streak FROM player_stats"));
    }

    @Test void existingStreakForSameDayDoesNotGetIncrementedAgain() throws Exception {
        sql("INSERT INTO player_stats(uuid,streak,last_streak_day) VALUES('" + player + "',7,'" + day + "')");
        QuestRewardStore.SetClaim result = store.claimSetWithStreak(player, day, "OVERWORLD");
        assertTrue(result.claimed());
        assertEquals(0, result.streak());
        assertEquals(7, count("SELECT streak FROM player_stats"));
    }

    @Test void invalidDayCannotCommitHalfOfSetReward() throws Exception {
        assertFalse(store.claimSetWithStreak(player, "invalid", "OVERWORLD").claimed());
        assertEquals(0, count("SELECT COUNT(*) FROM daily_set_rewards"));
        assertEquals(0, count("SELECT COUNT(*) FROM dq_wallet"));
        assertTrue(db.getAutoCommit());
    }

    @Test void failedDailyDeliveryRestoresInventoryAndKeepsRewardClaimable() throws Exception {
        addTask("one", 10);
        var delivered = new java.util.concurrent.atomic.AtomicInteger();
        assertFalse(store.claimTask(player, day, "one", 10, 3, () -> {
            delivered.set(1);
            throw new IllegalStateException("ItemSpawn cancelled");
        }, () -> delivered.set(0)));
        assertEquals(0, delivered.get());
        assertEquals(0, count("SELECT claimed FROM player_tasks"));
        assertEquals(0, count("SELECT COUNT(*) FROM dq_wallet"));
        assertEquals(0, count("SELECT COUNT(*) FROM player_stats"));
        assertTrue(store.claimTask(player, day, "one", 10, 3, delivered::incrementAndGet, () -> delivered.set(0)));
        assertFalse(store.claimTask(player, day, "one", 10, 3, delivered::incrementAndGet, () -> fail("Already claimed")));
        assertEquals(1, delivered.get());
    }

    @Test void failedWeeklyDeliveryKeepsProgressAndOneGlobalRewardAvailable() throws Exception {
        sql("INSERT INTO weekly_tasks VALUES('" + player + "','2026-W50','CRAFT',50,0)");
        WeeklyProgressStore.initialize(db);
        var restored = new java.util.concurrent.atomic.AtomicInteger();
        assertFalse(store.claimWeekly(player, "2026-W50", "CRAFT", 50, 10,
                () -> { throw new IllegalStateException("inventory unavailable"); }, restored::incrementAndGet));
        assertEquals(1, restored.get());
        assertEquals(0, count("SELECT claimed FROM weekly_tasks"));
        assertEquals(50, count("SELECT progress FROM weekly_challenge_progress"));
        assertTrue(store.claimWeekly(player, "2026-W50", "CRAFT", 50, 10));
    }

    @Test void failedStreakXpDeliveryRollsBackStreakBonusAndCurrency() throws Exception {
        sql("INSERT INTO player_stats(uuid,streak,last_streak_day) VALUES('" + player + "',6,'2026-12-12')");
        var restored = new java.util.concurrent.atomic.AtomicInteger();
        var result = store.claimSetWithStreak(player, day, "OVERWORLD", streak -> {
            assertEquals(7, streak);
            throw new IllegalStateException("XP unavailable");
        }, restored::incrementAndGet);
        assertFalse(result.claimed());
        assertEquals(1, restored.get());
        assertEquals(6, count("SELECT streak FROM player_stats"));
        assertEquals(0, count("SELECT COUNT(*) FROM daily_set_rewards"));
        assertEquals(0, count("SELECT COUNT(*) FROM dq_wallet"));
    }

    private void addTask(String id, int progress) throws Exception {
        sql("INSERT INTO player_tasks VALUES('" + player + "','" + day + "','" + id + "'," + progress + ",0)");
    }
    private void sql(String sql) throws Exception { try (var s = db.createStatement()) { s.execute(sql); } }
    private int count(String sql) throws Exception {
        try (var s = db.createStatement(); ResultSet result = s.executeQuery(sql)) { assertTrue(result.next()); return result.getInt(1); }
    }
}
