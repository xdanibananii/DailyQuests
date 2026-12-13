package pl.dailyquests;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class QuestProgressStoreTest {
    private static final UUID PLAYER = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final String DAY = "2026-12-13";
    private Connection db;
    private QuestProgressStore store;

    @BeforeEach void connect() throws SQLException {
        db = DriverManager.getConnection("jdbc:sqlite::memory:");
        execute("CREATE TABLE player_tasks(uuid TEXT,day TEXT,slot INTEGER,task_id TEXT,progress INTEGER DEFAULT 0,claimed INTEGER DEFAULT 0,PRIMARY KEY(uuid,day,slot))");
        execute("CREATE TABLE combo_progress(uuid TEXT,day TEXT,task_id TEXT,part INTEGER,progress INTEGER,PRIMARY KEY(uuid,day,task_id,part))");
        execute("CREATE TABLE quest_unique_events(uuid TEXT,day TEXT,task_id TEXT,event_type TEXT,event_key TEXT,PRIMARY KEY(uuid,day,task_id,event_type,event_key))");
        store = new QuestProgressStore(db, Logger.getAnonymousLogger());
    }

    @AfterEach void close() throws SQLException { db.close(); }

    @Test void duplicateEventDoesNotAdvanceAgain() throws SQLException {
        task("music", 0, 0, 0);

        assertTrue(advance("music", 1, "MUSIC", "MUSIC_DISC_CAT"));
        assertFalse(advance("music", 2, "MUSIC", "MUSIC_DISC_CAT"));

        assertEquals(1, scalar("SELECT progress FROM player_tasks"));
        assertEquals(1, scalar("SELECT COUNT(*) FROM quest_unique_events"));
        assertTrue(db.getAutoCommit());
    }

    @Test void sameDiscAndBiomeCountForSeparateAssignments() throws SQLException {
        task("old_music", 0, 0, 0);
        task("new_music", 1, 0, 0);
        task("old_biomes", 2, 0, 0);
        task("new_biomes", 3, 0, 0);

        for (String id : List.of("old_music", "new_music"))
            assertTrue(advance(id, 1, "MUSIC", "MUSIC_DISC_CAT"));
        for (String id : List.of("old_biomes", "new_biomes"))
            assertTrue(advance(id, 1, "BIOME", "NORMAL:minecraft:plains"));

        assertEquals(4, scalar("SELECT COUNT(*) FROM player_tasks WHERE progress=1"));
        assertEquals(4, scalar("SELECT COUNT(*) FROM quest_unique_events"));
    }

    @Test void comboFailureRollsBackNewMarkerAndEveryPart() throws SQLException {
        task("combo", 0, 1, 0);
        execute("INSERT INTO combo_progress VALUES('" + PLAYER + "','" + DAY + "','combo',0,7)");
        execute("INSERT INTO quest_unique_events VALUES('" + PLAYER + "','" + DAY + "','combo','BIOME','already_seen')");
        execute("CREATE TRIGGER reject_second_part BEFORE INSERT ON combo_progress WHEN NEW.part=1 BEGIN SELECT RAISE(FAIL,'part unavailable'); END");
        List<QuestProgressStore.PartProgress> parts = List.of(
                new QuestProgressStore.PartProgress(0, 8), new QuestProgressStore.PartProgress(1, 3));

        assertFalse(store.advance(PLAYER, DAY, "combo", 2, parts, "BIOME", "new_biome"));

        assertEquals(1, scalar("SELECT progress FROM player_tasks"));
        assertEquals(7, scalar("SELECT progress FROM combo_progress WHERE part=0"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM combo_progress WHERE part=1"));
        assertEquals(1, scalar("SELECT COUNT(*) FROM quest_unique_events WHERE event_key='already_seen'"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM quest_unique_events WHERE event_key='new_biome'"));
        assertTrue(db.getAutoCommit());

        execute("DROP TRIGGER reject_second_part");
        assertTrue(store.advance(PLAYER, DAY, "combo", 2, parts, "BIOME", "new_biome"));
        assertEquals(2, scalar("SELECT progress FROM player_tasks"));
        assertEquals(8, scalar("SELECT progress FROM combo_progress WHERE part=0"));
        assertEquals(3, scalar("SELECT progress FROM combo_progress WHERE part=1"));
    }

    @Test void claimedOrMissingTaskDoesNotConsumeUniqueEvent() throws SQLException {
        task("claimed", 0, 3, 1);

        assertFalse(advance("claimed", 4, "BIOME", "NORMAL:minecraft:desert"));
        assertFalse(advance("missing", 1, "BIOME", "NORMAL:minecraft:desert"));

        assertEquals(3, scalar("SELECT progress FROM player_tasks"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM quest_unique_events"));
    }

    @Test void conflictingAssignmentsRollBackInsteadOfUpdatingBothRows() throws SQLException {
        task("duplicate", 0, 0, 0);
        task("duplicate", 1, 0, 0);

        assertFalse(advance("duplicate", 1, "PLACE", "world:10:64:20"));

        assertEquals(2, scalar("SELECT COUNT(*) FROM player_tasks WHERE progress=0"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM quest_unique_events"));
    }

    @Test void ordinaryProgressNeedsNoUniqueMarker() throws SQLException {
        task("mining", 0, 0, 0);
        assertTrue(advance("mining", 12, "BREAK", null));
        assertEquals(12, scalar("SELECT progress FROM player_tasks"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM quest_unique_events"));
    }

    @Test void anotherTransactionIsNeitherCommittedNorRolledBack() throws SQLException {
        task("task", 0, 0, 0);
        db.setAutoCommit(false);
        execute("UPDATE player_tasks SET progress=5");

        assertFalse(advance("task", 6, "BIOME", "NORMAL:minecraft:plains"));
        assertFalse(db.getAutoCommit());
        assertEquals(5, scalar("SELECT progress FROM player_tasks"));

        db.rollback();
        db.setAutoCommit(true);
        assertEquals(0, scalar("SELECT progress FROM player_tasks"));
    }

    private boolean advance(String id, int progress, String type, String key) {
        return store.advance(PLAYER, DAY, id, progress, List.of(), type, key);
    }

    private void task(String id, int slot, int progress, int claimed) throws SQLException {
        execute("INSERT INTO player_tasks VALUES('" + PLAYER + "','" + DAY + "'," + slot + ",'" + id + "'," + progress + "," + claimed + ")");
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
