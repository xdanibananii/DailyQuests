package pl.dailyquests;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class QuestUniqueEventMigrationTest {
    private static final String UUID = "11111111-2222-3333-4444-555555555555";
    private static final String DAY = "2026-12-13";
    private Connection db;

    @BeforeEach void connect() throws SQLException {
        db = DriverManager.getConnection("jdbc:sqlite::memory:");
        execute("CREATE TABLE player_tasks(uuid TEXT,day TEXT,slot INTEGER,task_id TEXT,progress INTEGER DEFAULT 0,claimed INTEGER DEFAULT 0,PRIMARY KEY(uuid,day,slot))");
        execute("CREATE TABLE combo_progress(uuid TEXT,day TEXT,task_id TEXT,part INTEGER,progress INTEGER,PRIMARY KEY(uuid,day,task_id,part))");
        execute("CREATE TABLE quest_unique_events(uuid TEXT,day TEXT,task_id TEXT,event_type TEXT,event_key TEXT,PRIMARY KEY(uuid,day,task_id,event_type,event_key))");
        execute("CREATE TABLE quest_data_migrations(version TEXT PRIMARY KEY)");
        execute("CREATE TABLE quest_music_plays(uuid TEXT,day TEXT,disc TEXT,PRIMARY KEY(uuid,day,disc))");
        execute("CREATE TABLE quest_biome_visits(uuid TEXT,day TEXT,dimension TEXT,biome TEXT,PRIMARY KEY(uuid,day,dimension,biome))");
        execute("CREATE TABLE quest_placements(uuid TEXT,day TEXT,world TEXT,x INTEGER,y INTEGER,z INTEGER,PRIMARY KEY(uuid,day,world,x,y,z))");
    }

    @AfterEach void close() throws SQLException { db.close(); }

    @Test void importsProgressedAndClaimedAssignmentsWithCompatibleKeys() throws SQLException {
        task("music", 0, 2, 0);
        task("biome", 1, 0, 1);
        task("building", 2, 5, 0);
        execute("INSERT INTO quest_music_plays VALUES('" + UUID + "','" + DAY + "','MUSIC_DISC_CAT')");
        execute("INSERT INTO quest_biome_visits VALUES('" + UUID + "','" + DAY + "','NORMAL','minecraft:plains')");
        execute("INSERT INTO quest_placements VALUES('" + UUID + "','" + DAY + "','world-id',-12,64,5)");

        QuestUniqueEventMigration.migrate(db, Map.of(
                "music", Map.of("MUSIC", List.of()), "biome", Map.of("BIOME", List.of()), "building", Map.of("PLACE", List.of(), "PLANT", List.of())));

        assertEquals(4, scalar("SELECT COUNT(*) FROM quest_unique_events"));
        assertEquals(1, scalar("SELECT COUNT(*) FROM quest_unique_events WHERE task_id='music' AND event_type='MUSIC' AND event_key='MUSIC_DISC_CAT'"));
        assertEquals(1, scalar("SELECT COUNT(*) FROM quest_unique_events WHERE task_id='biome' AND event_type='BIOME' AND event_key='NORMAL:minecraft:plains'"));
        assertEquals(2, scalar("SELECT COUNT(*) FROM quest_unique_events WHERE task_id='building' AND event_key='world-id:-12:64:5'"));
        assertEquals(1, scalar("SELECT COUNT(*) FROM quest_data_migrations"));
        assertTrue(db.getAutoCommit());
    }

    @Test void newRerollDoesNotInheritDailyMarkersButPartialComboDoes() throws SQLException {
        task("rerolled", 0, 0, 0);
        task("partial_combo", 1, 0, 0);
        execute("INSERT INTO combo_progress VALUES('" + UUID + "','" + DAY + "','partial_combo',0,1)");
        execute("INSERT INTO quest_biome_visits VALUES('" + UUID + "','" + DAY + "','NORMAL','minecraft:forest')");

        QuestUniqueEventMigration.migrate(db, Map.of("rerolled", Map.of("BIOME", List.of()), "partial_combo", Map.of("BIOME", List.of(0))));

        assertEquals(0, scalar("SELECT COUNT(*) FROM quest_unique_events WHERE task_id='rerolled'"));
        assertEquals(1, scalar("SELECT COUNT(*) FROM quest_unique_events WHERE task_id='partial_combo'"));
        assertEquals(0, scalar("SELECT SUM(progress) FROM player_tasks"));
    }

    @Test void progressInAnotherComboPartDoesNotImportUnvisitedBiomes() throws SQLException {
        task("combat_done", 0, 1, 0);
        task("biome_started", 1, 0, 0);
        // Part zero is combat. Only part one is a BIOME objective.
        execute("INSERT INTO combo_progress VALUES('" + UUID + "','" + DAY + "','combat_done',0,10)");
        execute("INSERT INTO combo_progress VALUES('" + UUID + "','" + DAY + "','combat_done',1,0)");
        execute("INSERT INTO combo_progress VALUES('" + UUID + "','" + DAY + "','biome_started',1,1)");
        execute("INSERT INTO quest_biome_visits VALUES('" + UUID + "','" + DAY + "','NORMAL','minecraft:forest')");

        QuestUniqueEventMigration.migrate(db, Map.of(
                "combat_done", Map.of("KILL", List.of(0), "BIOME", List.of(1)),
                "biome_started", Map.of("KILL", List.of(0), "BIOME", List.of(1))));

        assertEquals(0, scalar("SELECT COUNT(*) FROM quest_unique_events WHERE task_id='combat_done'"));
        assertEquals(1, scalar("SELECT COUNT(*) FROM quest_unique_events WHERE task_id='biome_started'"));
        assertEquals(1, scalar("SELECT progress FROM player_tasks WHERE task_id='combat_done'"));
    }

    @Test void migrationRunsOnlyOnceAcrossRestartOrLaterReroll() throws SQLException {
        task("original", 0, 1, 0);
        execute("INSERT INTO quest_music_plays VALUES('" + UUID + "','" + DAY + "','MUSIC_DISC_CAT')");
        QuestUniqueEventMigration.migrate(db, Map.of("original", Map.of("MUSIC", List.of())));
        task("later_reroll", 1, 1, 0);
        execute("INSERT INTO quest_music_plays VALUES('" + UUID + "','" + DAY + "','MUSIC_DISC_13')");

        QuestUniqueEventMigration.migrate(db, Map.of("original", Map.of("MUSIC", List.of()), "later_reroll", Map.of("MUSIC", List.of())));

        assertEquals(1, scalar("SELECT COUNT(*) FROM quest_unique_events"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM quest_unique_events WHERE task_id='later_reroll'"));
        assertEquals(1, scalar("SELECT COUNT(*) FROM quest_data_migrations"));
    }

    @Test void failedCopyRollsBackAllNewMarkersAndCanRetry() throws SQLException {
        task("music", 0, 1, 0);
        task("biome", 1, 1, 0);
        execute("INSERT INTO quest_music_plays VALUES('" + UUID + "','" + DAY + "','MUSIC_DISC_CAT')");
        execute("INSERT INTO quest_biome_visits VALUES('" + UUID + "','" + DAY + "','NORMAL','minecraft:forest')");
        execute("CREATE TRIGGER reject_biome BEFORE INSERT ON quest_unique_events WHEN NEW.event_type='BIOME' BEGIN SELECT RAISE(FAIL,'copy unavailable'); END");
        Map<String, Map<String, List<Integer>>> types = new LinkedHashMap<>();
        types.put("music", Map.of("MUSIC", List.of()));
        types.put("biome", Map.of("BIOME", List.of()));

        assertThrows(SQLException.class, () -> QuestUniqueEventMigration.migrate(db, types));

        assertEquals(0, scalar("SELECT COUNT(*) FROM quest_unique_events"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM quest_data_migrations"));
        assertEquals(1, scalar("SELECT COUNT(*) FROM quest_music_plays"));
        assertEquals(1, scalar("SELECT COUNT(*) FROM quest_biome_visits"));
        assertTrue(db.getAutoCommit());

        execute("DROP TRIGGER reject_biome");
        QuestUniqueEventMigration.migrate(db, types);
        assertEquals(2, scalar("SELECT COUNT(*) FROM quest_unique_events"));
    }

    @Test void anotherTransactionIsNotCommittedByMigration() throws SQLException {
        task("music", 0, 0, 0);
        db.setAutoCommit(false);
        execute("UPDATE player_tasks SET progress=1");

        assertThrows(SQLException.class, () -> QuestUniqueEventMigration.migrate(db, Map.of("music", Map.of("MUSIC", List.of()))));

        assertFalse(db.getAutoCommit());
        assertEquals(0, scalar("SELECT COUNT(*) FROM quest_data_migrations"));
        db.rollback();
        db.setAutoCommit(true);
        assertEquals(0, scalar("SELECT progress FROM player_tasks"));
    }

    private void task(String id, int slot, int progress, int claimed) throws SQLException {
        execute("INSERT INTO player_tasks VALUES('" + UUID + "','" + DAY + "'," + slot + ",'" + id + "'," + progress + "," + claimed + ")");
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
