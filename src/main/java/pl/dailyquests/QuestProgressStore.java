package pl.dailyquests;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

/** Commits progress and its anti-repeat marker together, before changing the live cache. */
final class QuestProgressStore {
    record PartProgress(int index, int progress) { }

    private final Connection db;
    private final Logger logger;
    private record UniqueEvent(UUID player, String taskId, String type, String key) { }
    private final Set<UniqueEvent> recorded = new HashSet<>();
    private String recordedDay;

    QuestProgressStore(Connection db, Logger logger) {
        this.db = db;
        this.logger = logger;
    }

    boolean advance(UUID player, String day, String taskId, int progress,
                    List<PartProgress> parts, String eventType, String uniqueKey) {
        if (!day.equals(recordedDay)) { recorded.clear(); recordedDay = day; }
        UniqueEvent event = uniqueKey == null ? null : new UniqueEvent(player, taskId, eventType, uniqueKey);
        if (event != null && recorded.contains(event)) return false;
        boolean transaction = false;
        boolean transactionFinished = false;
        try {
            // This store runs synchronously on the server thread and owns its transaction.
            if (!db.getAutoCommit()) throw new SQLException("Niezakończona transakcja postępu");
            db.setAutoCommit(false);
            transaction = true;
            if (uniqueKey != null) {
                try (PreparedStatement marker = db.prepareStatement(
                        "INSERT OR IGNORE INTO quest_unique_events(uuid,day,task_id,event_type,event_key) VALUES(?,?,?,?,?)")) {
                    marker.setString(1, player.toString()); marker.setString(2, day);
                    marker.setString(3, taskId); marker.setString(4, eventType); marker.setString(5, uniqueKey);
                    if (marker.executeUpdate() == 0) {
                        db.rollback();
                        transactionFinished = true;
                        recorded.add(event);
                        return false;
                    }
                }
            }
            try (PreparedStatement task = db.prepareStatement(
                    "UPDATE player_tasks SET progress=? WHERE uuid=? AND day=? AND task_id=? AND claimed=0")) {
                task.setInt(1, progress); task.setString(2, player.toString());
                task.setString(3, day); task.setString(4, taskId);
                if (task.executeUpdate() != 1) {
                    db.rollback();
                    transactionFinished = true;
                    return false;
                }
            }
            if (!parts.isEmpty()) {
                try (PreparedStatement part = db.prepareStatement(
                        "INSERT INTO combo_progress(uuid,day,task_id,part,progress) VALUES(?,?,?,?,?) "
                                + "ON CONFLICT(uuid,day,task_id,part) DO UPDATE SET progress=excluded.progress")) {
                    for (PartProgress changed : parts) {
                        part.setString(1, player.toString()); part.setString(2, day);
                        part.setString(3, taskId); part.setInt(4, changed.index());
                        part.setInt(5, changed.progress()); part.addBatch();
                    }
                    part.executeBatch();
                }
            }
            db.commit();
            transactionFinished = true;
            if (event != null) recorded.add(event);
            return true;
        } catch (SQLException ex) {
            if (transaction) try { db.rollback(); transactionFinished = true; } catch (SQLException rollback) {
                logger.severe("Nie udało się wycofać postępu zadania: " + rollback.getMessage());
            }
            logger.warning("Nie udało się zapisać postępu zadania: " + ex.getMessage());
            return false;
        } finally {
            if (transactionFinished) try { db.setAutoCommit(true); } catch (SQLException ex) {
                logger.severe("Nie udało się zakończyć transakcji postępu: " + ex.getMessage());
            }
        }
    }

    void forgetPlayer(UUID player) { recorded.removeIf(event -> event.player().equals(player)); }
}
