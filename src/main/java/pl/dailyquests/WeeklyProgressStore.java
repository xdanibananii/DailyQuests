package pl.dailyquests;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.logging.Logger;

/** Preserve each challenge's progress while keeping one reward claim per player and week. */
final class WeeklyProgressStore {
    record State(int progress, boolean claimed) { }
    private final Connection db;
    private final Logger logger;

    WeeklyProgressStore(Connection db, Logger logger) { this.db = db; this.logger = logger; }

    static void initialize(Connection db) throws SQLException {
        try (Statement statement = db.createStatement()) {
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS weekly_challenge_progress (uuid TEXT NOT NULL, week TEXT NOT NULL, challenge_id TEXT NOT NULL, progress INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(uuid,week,challenge_id))");
            statement.executeUpdate("INSERT OR IGNORE INTO weekly_challenge_progress(uuid,week,challenge_id,progress) SELECT uuid,week,challenge_id,MAX(0,progress) FROM weekly_tasks WHERE challenge_id<>''");
        }
    }

    State read(UUID player, String week, String challenge) throws SQLException {
        try (PreparedStatement query = db.prepareStatement(
                "SELECT COALESCE((SELECT progress FROM weekly_challenge_progress WHERE uuid=? AND week=? AND challenge_id=?),0), COALESCE((SELECT claimed FROM weekly_tasks WHERE uuid=? AND week=?),0)")) {
            query.setString(1, player.toString()); query.setString(2, week); query.setString(3, challenge);
            query.setString(4, player.toString()); query.setString(5, week);
            try (ResultSet result = query.executeQuery()) {
                result.next();
                return new State(Math.max(0, result.getInt(1)), result.getInt(2) == 1);
            }
        }
    }

    int advance(UUID player, String week, String challenge, int amount, int required) throws SQLException {
        if (amount <= 0 || required <= 0) return read(player, week, challenge).progress();
        if (!db.getAutoCommit()) throw new SQLException("Niezakończona transakcja przed postępem tygodniowym");
        db.setAutoCommit(false);
        boolean transactionFinished = false;
        try {
            State before = read(player, week, challenge);
            if (before.claimed() || before.progress() >= required) { db.rollback(); transactionFinished = true; return before.progress(); }
            int next = (int) Math.min(required, (long) before.progress() + amount);
            try (PreparedStatement progress = db.prepareStatement(
                    "INSERT INTO weekly_challenge_progress(uuid,week,challenge_id,progress) VALUES(?,?,?,?) ON CONFLICT(uuid,week,challenge_id) DO UPDATE SET progress=excluded.progress")) {
                progress.setString(1, player.toString()); progress.setString(2, week);
                progress.setString(3, challenge); progress.setInt(4, next); progress.executeUpdate();
            }
            // Retain the legacy row for the existing once-per-week claim and backwards-compatible data inspection.
            try (PreparedStatement current = db.prepareStatement(
                    "INSERT INTO weekly_tasks(uuid,week,progress,claimed,challenge_id) VALUES(?,?,?,0,?) ON CONFLICT(uuid,week) DO UPDATE SET progress=excluded.progress,challenge_id=excluded.challenge_id WHERE weekly_tasks.claimed=0")) {
                current.setString(1, player.toString()); current.setString(2, week);
                current.setInt(3, next); current.setString(4, challenge); current.executeUpdate();
            }
            db.commit();
            transactionFinished = true;
            return next;
        } catch (SQLException ex) {
            try { db.rollback(); transactionFinished = true; } catch (SQLException rollback) { ex.addSuppressed(rollback); }
            throw ex;
        } finally {
            if (transactionFinished) try { db.setAutoCommit(true); }
            catch (SQLException ex) { logger.severe("Nie przywrócono autoCommit po postępie tygodniowym: " + ex.getMessage()); }
        }
    }
}
