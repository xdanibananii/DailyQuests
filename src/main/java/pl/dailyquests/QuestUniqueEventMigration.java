package pl.dailyquests;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Preserves already counted events when moving daily markers to individual assignments. */
final class QuestUniqueEventMigration {
    private QuestUniqueEventMigration() { }

    // Per task: objective type -> matching combo part indices; an empty list denotes a single objective.
    static void migrate(Connection db, Map<String, Map<String, List<Integer>>> taskTypes) throws SQLException {
        if (!db.getAutoCommit()) throw new SQLException("Niezakończona transakcja przed migracją zdarzeń");
        try (Statement query = db.createStatement(); ResultSet done = query.executeQuery(
                "SELECT 1 FROM quest_data_migrations WHERE version='unique-events-v1'")) {
            if (done.next()) return;
        }
        db.setAutoCommit(false);
        boolean transactionFinished = false;
        try {
            for (Map.Entry<String, Map<String, List<Integer>>> entry : taskTypes.entrySet()) {
                for (Map.Entry<String, List<Integer>> objective : entry.getValue().entrySet()) {
                    String type = objective.getKey();
                    List<Integer> indices = objective.getValue();
                    String table;
                    String key;
                    switch (type) {
                        case "MUSIC" -> { table = "quest_music_plays"; key = "e.disc"; }
                        case "BIOME" -> { table = "quest_biome_visits"; key = "e.dimension || ':' || e.biome"; }
                        case "PLACE", "PLANT" -> {
                            table = "quest_placements";
                            key = "e.world || ':' || e.x || ':' || e.y || ':' || e.z";
                        }
                        default -> { continue; }
                    }
                    String progressed = indices.isEmpty() ? "t.progress>0"
                            : "EXISTS (SELECT 1 FROM combo_progress c WHERE c.uuid=t.uuid AND c.day=t.day "
                            + "AND c.task_id=t.task_id AND c.part IN ("
                            + String.join(",", Collections.nCopies(indices.size(), "?")) + ") AND c.progress>0)";
                    try (PreparedStatement copy = db.prepareStatement(
                            "INSERT OR IGNORE INTO quest_unique_events(uuid,day,task_id,event_type,event_key) "
                                    + "SELECT e.uuid,e.day,?,?," + key + " FROM " + table + " e "
                                    + "WHERE EXISTS (SELECT 1 FROM player_tasks t WHERE t.uuid=e.uuid AND t.day=e.day AND t.task_id=? "
                                    + "AND (t.claimed=1 OR " + progressed + "))")) {
                        copy.setString(1, entry.getKey()); copy.setString(2, type); copy.setString(3, entry.getKey());
                        for (int i = 0; i < indices.size(); i++) copy.setInt(i + 4, indices.get(i));
                        copy.executeUpdate();
                    }
                }
            }
            try (Statement done = db.createStatement()) {
                done.executeUpdate("INSERT INTO quest_data_migrations(version) VALUES('unique-events-v1')");
            }
            db.commit();
            transactionFinished = true;
        } catch (SQLException ex) {
            try { db.rollback(); transactionFinished = true; } catch (SQLException rollback) { ex.addSuppressed(rollback); }
            throw ex;
        } finally {
            if (transactionFinished) db.setAutoCommit(true);
        }
    }
}
