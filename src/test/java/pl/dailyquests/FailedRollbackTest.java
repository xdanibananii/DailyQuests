package pl.dailyquests;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import static org.junit.jupiter.api.Assertions.*;

/** Enabling JDBC autoCommit after a failed rollback can silently commit rejected work. */
class FailedRollbackTest {
    private Connection db;
    private Connection broken;
    private final UUID player = UUID.randomUUID();
    private final Logger logger = Logger.getAnonymousLogger();
    private static final String DAY = "2026-12-13";

    @BeforeEach void setup() throws Exception {
        db = DriverManager.getConnection("jdbc:sqlite::memory:");
        sql("CREATE TABLE player_tasks(uuid TEXT,day TEXT,task_id TEXT,progress INTEGER,claimed INTEGER)");
        sql("CREATE TABLE player_stats(uuid TEXT PRIMARY KEY,total_completed INTEGER DEFAULT 0)");
        sql("CREATE TABLE dq_wallet(uuid TEXT PRIMARY KEY,stars INTEGER)");
        sql("CREATE TABLE weekly_tasks(uuid TEXT,week TEXT,progress INTEGER,claimed INTEGER,challenge_id TEXT,PRIMARY KEY(uuid,week))");
        sql("CREATE TABLE quest_data_migrations(version TEXT PRIMARY KEY)");
        sql("CREATE TABLE placed_wood_blocks(world TEXT,x INTEGER,y INTEGER,z INTEGER,material TEXT,PRIMARY KEY(world,x,y,z))");
        sql("INSERT INTO player_tasks VALUES('" + player + "','" + DAY + "','task',10,0)");
        WeeklyProgressStore.initialize(db);
        broken = (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class}, (proxy, method, args) -> {
            if (method.getName().equals("commit") || method.getName().equals("rollback")) throw new SQLException("Injected transaction failure");
            try { return method.invoke(db, args); }
            catch (InvocationTargetException ex) { throw ex.getCause(); }
        });
    }
    @AfterEach void close() throws Exception { db.close(); }

    @Test void rewardClaimDoesNotCommitWhenBothCommitAndRollbackFail() throws Exception {
        assertFalse(new QuestRewardStore(broken, logger).claimTask(player, DAY, "task", 10, 3));
        finishManually();
        assertEquals(0, scalar("SELECT claimed FROM player_tasks"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM dq_wallet"));
    }

    @Test void questProgressDoesNotCommitWhenBothCommitAndRollbackFail() throws Exception {
        assertFalse(new QuestProgressStore(broken, logger).advance(player, DAY, "task", 20, List.of(), "KILL", null));
        finishManually();
        assertEquals(10, scalar("SELECT progress FROM player_tasks"));
    }

    @Test void weeklyProgressDoesNotCommitWhenBothCommitAndRollbackFail() throws Exception {
        assertThrows(SQLException.class, () -> new WeeklyProgressStore(broken, logger).advance(player, "2026-W50", "WALK", 5, 10));
        finishManually();
        assertEquals(0, scalar("SELECT COUNT(*) FROM weekly_challenge_progress"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM weekly_tasks"));
    }

    @Test void migrationCannotMarkItselfCompleteAfterFailedRollback() throws Exception {
        assertThrows(SQLException.class, () -> QuestUniqueEventMigration.migrate(broken, Map.of()));
        finishManually();
        assertEquals(0, scalar("SELECT COUNT(*) FROM quest_data_migrations"));
    }

    @Test void pistonMoveKeepsPersistedOriginAndFailsClosedAfterRollbackFailure() throws Exception {
        sql("INSERT INTO placed_wood_blocks VALUES('world',1,2,3,'OAK_LOG')");
        var tracker = new PlacedBlockTracker(broken, logger, ignored -> true);
        var origin = new PlacedBlockTracker.Position("world", 1, 2, 3);
        assertFalse(tracker.move(List.of(origin), 1, 0, 0));
        finishManually();
        assertEquals(1, scalar("SELECT COUNT(*) FROM placed_wood_blocks WHERE x=1"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM placed_wood_blocks WHERE x=2"));
        assertTrue(tracker.consume(origin.shift(1, 0, 0))); // Conservative in-memory fallback.
    }

    private void finishManually() throws Exception {
        assertFalse(db.getAutoCommit(), "A failed rollback must leave the connection blocked, not commit rejected changes");
        db.rollback(); db.setAutoCommit(true);
    }
    private void sql(String value) throws Exception { try (var s = db.createStatement()) { s.execute(value); } }
    private int scalar(String value) throws Exception { try (var s = db.createStatement(); var r = s.executeQuery(value)) { assertTrue(r.next()); return r.getInt(1); } }
}
