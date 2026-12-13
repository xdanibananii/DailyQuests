package pl.dailyquests;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.UUID;
import java.util.logging.Logger;
import static org.junit.jupiter.api.Assertions.*;

class WeeklyProgressStoreTest {
    private Connection db;
    private WeeklyProgressStore progress;
    private QuestRewardStore rewards;
    private final UUID player = UUID.randomUUID();
    private final String week = "2026-W50";

    @BeforeEach void setup() throws Exception {
        db = DriverManager.getConnection("jdbc:sqlite::memory:");
        sql("CREATE TABLE weekly_tasks(uuid TEXT,week TEXT,progress INTEGER,claimed INTEGER,challenge_id TEXT,PRIMARY KEY(uuid,week))");
        sql("CREATE TABLE dq_wallet(uuid TEXT PRIMARY KEY,stars INTEGER)");
        WeeklyProgressStore.initialize(db);
        progress = new WeeklyProgressStore(db, Logger.getAnonymousLogger());
        rewards = new QuestRewardStore(db, Logger.getAnonymousLogger());
    }
    @AfterEach void close() throws Exception { db.close(); }

    @Test void dimensionToggleAndRestartPreserveProgressOfBothChallenges() throws Exception {
        assertEquals(12, progress.advance(player, week, "NETHER", 12, 24));
        assertEquals(50, progress.advance(player, week, "WALK", 50, 100));
        WeeklyProgressStore.initialize(db);
        progress = new WeeklyProgressStore(db, Logger.getAnonymousLogger());
        assertEquals(18, progress.advance(player, week, "NETHER", 6, 24));
        assertEquals(50, progress.read(player, week, "WALK").progress());
        assertEquals(0, progress.read(player, "2026-W51", "NETHER").progress());
    }

    @Test void claimRemainsOncePerWeekAfterSwitchingChallenge() throws Exception {
        progress.advance(player, week, "NETHER", 24, 24);
        progress.advance(player, week, "WALK", 100, 100);
        assertTrue(rewards.claimWeekly(player, week, "NETHER", 24, 10));
        assertFalse(rewards.claimWeekly(player, week, "WALK", 100, 10));
        assertTrue(progress.read(player, week, "WALK").claimed());
        assertEquals(10, scalar("SELECT stars FROM dq_wallet"));
        assertEquals(0, progress.advance(player, week, "OTHER", 20, 100));
    }

    @Test void migrationRetainsExistingProgressAndClaimAndIsIdempotent() throws Exception {
        sql("INSERT INTO weekly_tasks VALUES('" + player + "','" + week + "',40,1,'OLD')");
        WeeklyProgressStore.initialize(db);
        WeeklyProgressStore.initialize(db);
        assertEquals(new WeeklyProgressStore.State(40, true), progress.read(player, week, "OLD"));
        assertEquals(1, scalar("SELECT COUNT(*) FROM weekly_challenge_progress"));
        assertFalse(rewards.claimWeekly(player, week, "OLD", 40, 10));
    }

    @Test void failedMirrorWriteRollsBackProgressAndCanBeRetried() throws Exception {
        progress.advance(player, week, "A", 3, 10);
        sql("CREATE TRIGGER broken_week BEFORE UPDATE ON weekly_tasks BEGIN SELECT RAISE(ABORT,'disk error'); END");
        assertThrows(java.sql.SQLException.class, () -> progress.advance(player, week, "A", 4, 10));
        assertEquals(3, progress.read(player, week, "A").progress());
        assertTrue(db.getAutoCommit());
        sql("DROP TRIGGER broken_week");
        assertEquals(7, progress.advance(player, week, "A", 4, 10));
    }

    @Test void largeEventsCapWithoutIntegerOverflowAndNestedTransactionIsUntouched() throws Exception {
        progress.advance(player, week, "A", Integer.MAX_VALUE - 1, Integer.MAX_VALUE);
        assertEquals(Integer.MAX_VALUE, progress.advance(player, week, "A", 100, Integer.MAX_VALUE));
        db.setAutoCommit(false);
        assertThrows(java.sql.SQLException.class, () -> progress.advance(player, week, "B", 1, 10));
        assertFalse(db.getAutoCommit());
        db.rollback(); db.setAutoCommit(true);
        assertEquals(0, progress.read(player, week, "B").progress());
    }

    private void sql(String value) throws Exception { try (var s = db.createStatement()) { s.execute(value); } }
    private int scalar(String value) throws Exception { try (var s = db.createStatement(); var r = s.executeQuery(value)) { assertTrue(r.next()); return r.getInt(1); } }
}
